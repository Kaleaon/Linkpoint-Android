package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpDockSlot
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.audioClickable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor
import android.view.PointerIcon as AndroidPointerIcon

/**
 * Canonical 1440x900 desktop floater geometry and viewport-bounds tests covering all 20 floaters
 * defined in `linkpoint-design/docs/react/src/theme/constants.js`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1440dp-h900dp-land")
class DesktopFloatersComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        closeAllCanonicalFloaters()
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

    @Test
    fun rightDockedFloaterRegistersSystemGestureExclusionScopedToResizeHandle() {
        for (panelId in host.layoutState.value.panels.keys) {
            host.closeLayoutPanel(panelId)
            if (host.layoutState.value.panels[panelId]?.open == true) {
                host.minimiseLayoutPanel(panelId)
            }
        }
        // Chat is permanent chrome: closeLayoutPanel deliberately leaves it open.
        // Minimise it so only inventory contributes a visible resize handle.
        assertTrue(host.layoutState.value.panels.getValue("chat").open)
        host.minimiseLayoutPanel("chat")
        assertTrue(host.layoutState.value.panels.getValue("chat").minimised)
        // Dock inventory flush against the right edge of the 1440x900 viewport.
        host.floatLayoutPanel("inventory", LpRect(xDp = 1094, yDp = 48, widthDp = 346, heightDp = 400))

        var hostView: View? = null
        composeRule.setContent {
            hostView = LocalView.current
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

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val floaterBounds = composeRule.onNodeWithTag("desktop_floater_inventory").getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("floater_resize_chat").assertDoesNotExist()
        val resizeNode = composeRule.onNodeWithTag("floater_resize_inventory")
        val _ = resizeNode.assertIsDisplayed()
        val resizeBounds = resizeNode.getUnclippedBoundsInRoot()

        val exclusionRects = view.systemGestureExclusionRects
        assertEquals("Expected exactly one systemGestureExclusion rect for the resize handle", 1, exclusionRects.size)
        val rect = exclusionRects.single()
        val expectedWidthPx = resizeBounds.width.value * density
        val expectedHeightPx = resizeBounds.height.value * density
        assertTrue(
            "Resize exclusion width (${rect.width()}) should match handle width ($expectedWidthPx)",
            abs(rect.width() - expectedWidthPx) <= 2f,
        )
        assertTrue(
            "Resize exclusion height (${rect.height()}) should match handle height ($expectedHeightPx)",
            abs(rect.height() - expectedHeightPx) <= 2f,
        )
        assertTrue(
            "Resize exclusion height (${rect.height() / density}dp) must be strictly smaller than full floater height (${floaterBounds.height.value}dp)",
            rect.height() / density < floaterBounds.height.value / 2f,
        )
        assertTrue(
            "Resize exclusion height (${rect.height() / density}dp) must stay well under Android's 200dp edge cap",
            rect.height() / density <= 200f,
        )
    }

    @Test
    fun minimiseAndRestorePreservesSaveableStateAndScrollPositionWhileDisposingBody() {
        closeAllCanonicalFloaters()
        host.floatLayoutPanel("teleport", LpRect(xDp = 80, yDp = 80, widthDp = 420, heightDp = 400))

        val activeCompositions = mutableMapOf<String, Int>()
        val latestListStates = mutableMapOf<String, LazyListState>()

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
                        StatefulTestFloaterBody(
                            panelId = panelId,
                            activeCompositions = activeCompositions,
                            latestListStates = latestListStates,
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, activeCompositions["teleport"])
        composeRule.onNodeWithTag("stateful_input_teleport").performTextInput("Ahern/128/128/25")
        val _ = composeRule.onNodeWithTag("stateful_list_teleport").performScrollToIndex(15)
        composeRule.waitForIdle()

        val scrolledIndexBeforeMinimise = requireNotNull(latestListStates["teleport"]).firstVisibleItemIndex
        assertTrue("Expected list to scroll before minimise", scrolledIndexBeforeMinimise >= 10)

        val _ = composeRule.onNodeWithTag("floater_minimise_teleport").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_floater_teleport").assertDoesNotExist()
        assertEquals("Minimised floater body must be disposed", 0, activeCompositions["teleport"])

        val _ = composeRule.onNodeWithTag("desktop_restore_teleport").performClick()
        composeRule.waitForIdle()

        assertEquals(1, activeCompositions["teleport"])
        val _ = composeRule.onNodeWithTag("stateful_input_teleport").assertTextEquals("Ahern/128/128/25")
        assertEquals(
            "Restored floater must preserve LazyListState scroll index",
            scrolledIndexBeforeMinimise,
            requireNotNull(latestListStates["teleport"]).firstVisibleItemIndex,
        )
    }

    @Test
    fun shadeAndUnshadePreservesSaveableStateAndScrollPositionWhileDisposingBody() {
        closeAllCanonicalFloaters()
        host.floatLayoutPanel("search", LpRect(xDp = 120, yDp = 80, widthDp = 420, heightDp = 400))

        val activeCompositions = mutableMapOf<String, Int>()
        val latestListStates = mutableMapOf<String, LazyListState>()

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
                        StatefulTestFloaterBody(
                            panelId = panelId,
                            activeCompositions = activeCompositions,
                            latestListStates = latestListStates,
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("stateful_input_search").performTextInput("vintage sandbox")
        val _ = composeRule.onNodeWithTag("stateful_list_search").performScrollToIndex(12)
        composeRule.waitForIdle()

        val scrolledIndexBeforeShade = requireNotNull(latestListStates["search"]).firstVisibleItemIndex
        assertTrue("Expected list to scroll before shade", scrolledIndexBeforeShade >= 8)

        val _ = composeRule.onNodeWithTag("floater_shade_search").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floater_body_search").assertDoesNotExist()
        assertEquals("Shaded floater body must be disposed", 0, activeCompositions["search"])

        val _ = composeRule.onNodeWithTag("floater_shade_search").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floater_body_search").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stateful_input_search").assertTextEquals("vintage sandbox")
        assertEquals(
            "Unshaded floater must preserve LazyListState scroll index",
            scrolledIndexBeforeShade,
            requireNotNull(latestListStates["search"]).firstVisibleItemIndex,
        )
    }

    @Test
    fun zenModeTogglePreservesSaveableStateAndScrollPositionAcrossOpenFloaters() {
        closeAllCanonicalFloaters()
        host.floatLayoutPanel("teleport", LpRect(xDp = 60, yDp = 60, widthDp = 420, heightDp = 400))
        host.floatLayoutPanel("search", LpRect(xDp = 520, yDp = 60, widthDp = 420, heightDp = 400))

        val activeCompositions = mutableMapOf<String, Int>()
        val latestListStates = mutableMapOf<String, LazyListState>()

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
                        StatefulTestFloaterBody(
                            panelId = panelId,
                            activeCompositions = activeCompositions,
                            latestListStates = latestListStates,
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("stateful_input_teleport").performTextInput("Morris/64/64/30")
        val _ = composeRule.onNodeWithTag("stateful_list_teleport").performScrollToIndex(14)
        composeRule.onNodeWithTag("stateful_input_search").performTextInput("music clubs")
        val _ = composeRule.onNodeWithTag("stateful_list_search").performScrollToIndex(10)
        composeRule.waitForIdle()

        val teleportIndexBeforeZen = requireNotNull(latestListStates["teleport"]).firstVisibleItemIndex
        val searchIndexBeforeZen = requireNotNull(latestListStates["search"]).firstVisibleItemIndex

        composeRule.runOnIdle {
            val _ = host.layoutPackController.updateState { LpLayoutModel.setZen(it, true) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_floater_teleport").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_search").assertDoesNotExist()
        assertEquals(0, activeCompositions["teleport"])
        assertEquals(0, activeCompositions["search"])

        composeRule.runOnIdle {
            val _ = host.layoutPackController.updateState { LpLayoutModel.setZen(it, false) }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("stateful_input_teleport").assertTextEquals("Morris/64/64/30")
        val _ = composeRule.onNodeWithTag("stateful_input_search").assertTextEquals("music clubs")
        assertEquals(teleportIndexBeforeZen, requireNotNull(latestListStates["teleport"]).firstVisibleItemIndex)
        assertEquals(searchIndexBeforeZen, requireNotNull(latestListStates["search"]).firstVisibleItemIndex)
    }

    @Test
    fun zenModeRoundTripKeepsDesktopFloatersHostMountedForwardsZenToWorldViewportAndPreservesSaveableState() {
        closeAllCanonicalFloaters()
        host.floatLayoutPanel("teleport", LpRect(xDp = 60, yDp = 60, widthDp = 420, heightDp = 400))

        val activeCompositions = mutableMapOf<String, Int>()
        val latestListStates = mutableMapOf<String, LazyListState>()
        var hostMountCount = 0
        var hostDisposeCount = 0
        var latestWorldViewportZen: Boolean? = null
        var isZen by mutableStateOf(false)
        var desktopMoreModalOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                val useDesktopFloaters = shouldUseDesktopFloaters(
                    destination = NavDestination.WORLD,
                    pocketModeEnabled = false,
                    splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                )
                if (useDesktopFloaters) {
                    DisposableEffect(Unit) {
                        hostMountCount++
                        onDispose { hostDisposeCount++ }
                    }
                    val showDesktopMoreModal = shouldShowDesktopMoreModal(
                        desktopMoreModalOpen = desktopMoreModalOpen,
                        isZen = isZen,
                    )
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, viewportIsZen, _, _ ->
                            latestWorldViewportZen = viewportIsZen
                            Box(Modifier.fillMaxSize().testTag("fake_world_viewport")) {
                                if (!viewportIsZen) {
                                    Text(
                                        text = "HUD Chrome",
                                        modifier = Modifier.testTag("fake_world_hud_chrome"),
                                    )
                                }
                            }
                        },
                        activeModalTitle = if (showDesktopMoreModal) "More" else null,
                        onDismissModal = if (showDesktopMoreModal) ({ desktopMoreModalOpen = false }) else null,
                        modalContent = if (showDesktopMoreModal) {
                            {
                                Text(
                                    text = "More Modal Body",
                                    modifier = Modifier.testTag("fake_desktop_more_modal"),
                                )
                            }
                        } else {
                            null
                        },
                        panelContentOverride = { panelId ->
                            StatefulTestFloaterBody(
                                panelId = panelId,
                                activeCompositions = activeCompositions,
                                latestListStates = latestListStates,
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, hostMountCount)
        assertEquals(0, hostDisposeCount)
        assertEquals(false, latestWorldViewportZen)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("fake_world_hud_chrome").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("fake_desktop_more_modal").assertIsDisplayed()

        // Dismiss modal momentarily to interact with the floater, then re-open modal before Zen toggle.
        composeRule.runOnIdle { desktopMoreModalOpen = false }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("stateful_input_teleport").performTextInput("Ahern/128/128/24")
        val _ = composeRule.onNodeWithTag("stateful_list_teleport").performScrollToIndex(12)
        composeRule.waitForIdle()
        val scrollIndexBeforeZen = requireNotNull(latestListStates["teleport"]).firstVisibleItemIndex

        composeRule.runOnIdle { desktopMoreModalOpen = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("fake_desktop_more_modal").assertIsDisplayed()

        // Enable Zen mode: DesktopFloatersHost stays mounted, worldViewport receives isZen = true,
        // HUD chrome, floaters, and desktop modal overlay are all hidden.
        composeRule.runOnIdle {
            isZen = true
            val _ = host.layoutPackController.setZen(true)
        }
        composeRule.waitForIdle()

        assertEquals(1, hostMountCount)
        assertEquals(0, hostDisposeCount)
        assertEquals(true, latestWorldViewportZen)
        val _ = composeRule.onNodeWithTag("desktop_floaters_host").assertIsDisplayed()
        composeRule.onNodeWithTag("fake_world_hud_chrome").assertDoesNotExist()
        composeRule.onNodeWithTag("fake_desktop_more_modal").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_teleport").assertDoesNotExist()
        assertEquals(0, activeCompositions["teleport"])

        // Disable Zen mode: HUD chrome and floater return with exact rememberSaveable state intact.
        composeRule.runOnIdle {
            isZen = false
            desktopMoreModalOpen = false
            val _ = host.layoutPackController.setZen(false)
        }
        composeRule.waitForIdle()

        assertEquals(1, hostMountCount)
        assertEquals(0, hostDisposeCount)
        assertEquals(false, latestWorldViewportZen)
        val _ = composeRule.onNodeWithTag("fake_world_hud_chrome").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stateful_input_teleport").assertTextEquals("Ahern/128/128/24")
        assertEquals(scrollIndexBeforeZen, requireNotNull(latestListStates["teleport"]).firstVisibleItemIndex)
    }

    @Test
    fun closingFloaterViaFrameTaskbarOrWhileMinimisedClearsSavedStateOnReopen() {
        closeAllCanonicalFloaters()
        host.floatLayoutPanel("teleport", LpRect(xDp = 60, yDp = 60, widthDp = 420, heightDp = 400))
        host.floatLayoutPanel("search", LpRect(xDp = 520, yDp = 60, widthDp = 420, heightDp = 400))

        val activeCompositions = mutableMapOf<String, Int>()
        val latestListStates = mutableMapOf<String, LazyListState>()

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
                        StatefulTestFloaterBody(
                            panelId = panelId,
                            activeCompositions = activeCompositions,
                            latestListStates = latestListStates,
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Close via FloaterWindowFrame close button -> reopen starts fresh.
        composeRule.onNodeWithTag("stateful_input_teleport").performTextInput("closed-via-frame")
        val _ = composeRule.onNodeWithTag("floater_close_teleport").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_teleport").assertDoesNotExist()

        composeRule.runOnIdle {
            host.floatLayoutPanel("teleport", LpRect(xDp = 60, yDp = 60, widthDp = 420, heightDp = 400))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stateful_input_teleport").assertTextEquals("")

        // 2. Close while minimized -> reopen starts fresh.
        composeRule.onNodeWithTag("stateful_input_teleport").performTextInput("closed-while-minimised")
        val _ = composeRule.onNodeWithTag("floater_minimise_teleport").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            host.closeLayoutPanel("teleport")
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            host.floatLayoutPanel("teleport", LpRect(xDp = 60, yDp = 60, widthDp = 420, heightDp = 400))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stateful_input_teleport").assertTextEquals("")

        // 3. Close via DesktopChrome taskbar toggle -> reopen starts fresh.
        composeRule.onNodeWithTag("stateful_input_search").performTextInput("closed-via-taskbar")
        composeRule.runOnIdle {
            toggleDesktopFloaterInWorkspace(
                floaterId = "search",
                host = host,
                isDesktopFloatersMode = true,
                onPinWorldDestination = {},
                onSelectDestination = {},
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_search").assertDoesNotExist()

        composeRule.runOnIdle {
            host.floatLayoutPanel("search", LpRect(xDp = 520, yDp = 60, widthDp = 420, heightDp = 400))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stateful_input_search").assertTextEquals("")
    }

    @Test
    fun secondaryInventoryFloatersPreserveAndClearStateIndependentlyAndOnCloseAll() {
        closeAllCanonicalFloaters()
        host.floatLayoutPanel("inventory", LpRect(xDp = 60, yDp = 60, widthDp = 420, heightDp = 400))
        val secondaryId = requireNotNull(host.openNewInventoryWindow())
        assertEquals("inventory#2", secondaryId)
        host.floatLayoutPanel(secondaryId, LpRect(xDp = 520, yDp = 60, widthDp = 420, heightDp = 400))

        val activeCompositions = mutableMapOf<String, Int>()
        val latestListStates = mutableMapOf<String, LazyListState>()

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
                        StatefulTestFloaterBody(
                            panelId = panelId,
                            activeCompositions = activeCompositions,
                            latestListStates = latestListStates,
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("stateful_input_inventory").performTextInput("primary-filter")
        composeRule.onNodeWithTag("stateful_input_$secondaryId").performTextInput("secondary-filter")
        composeRule.waitForIdle()

        // Minimize and restore secondary inventory window independently.
        val _ = composeRule.onNodeWithTag("floater_minimise_$secondaryId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_restore_$secondaryId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("stateful_input_inventory").assertTextEquals("primary-filter")
        val _ = composeRule.onNodeWithTag("stateful_input_$secondaryId").assertTextEquals("secondary-filter")

        // Close secondary inventory window -> primary keeps state, reopened secondary starts fresh.
        val _ = composeRule.onNodeWithTag("floater_close_$secondaryId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("stateful_input_inventory").assertTextEquals("primary-filter")
        composeRule.runOnIdle {
            val reopened = requireNotNull(host.openNewInventoryWindow())
            assertEquals("inventory#2", reopened)
            host.floatLayoutPanel(reopened, LpRect(xDp = 520, yDp = 60, widthDp = 420, heightDp = 400))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stateful_input_$secondaryId").assertTextEquals("")

        // Close all inventory windows -> both primary and secondary clear saved state.
        composeRule.onNodeWithTag("stateful_input_$secondaryId").performTextInput("secondary-before-close-all")
        composeRule.runOnIdle {
            host.closeAllInventoryWindows()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_$secondaryId").assertDoesNotExist()

        composeRule.runOnIdle {
            host.floatLayoutPanel("inventory", LpRect(xDp = 60, yDp = 60, widthDp = 420, heightDp = 400))
            val reopened = requireNotNull(host.openNewInventoryWindow())
            host.floatLayoutPanel(reopened, LpRect(xDp = 520, yDp = 60, widthDp = 420, heightDp = 400))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stateful_input_inventory").assertTextEquals("")
        val _ = composeRule.onNodeWithTag("stateful_input_$secondaryId").assertTextEquals("")
    }

    @Test
    fun realTeleportFloaterPreservesSlurlInputAcrossMinimiseShadeZenAndResetsOnClose() {
        closeAllCanonicalFloaters()
        host.floatLayoutPanel("teleport", LpRect(xDp = 80, yDp = 60, widthDp = 460, heightDp = 480))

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
                )
            }
        }
        composeRule.waitForIdle()

        val typedSlurl = "secondlife://Ahern/128/128/25"
        composeRule.onNodeWithTag("teleport_slurl_input").performTextInput(typedSlurl)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_slurl_input").assertTextContains(typedSlurl)

        // Minimize & restore
        val _ = composeRule.onNodeWithTag("floater_minimise_teleport").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_restore_teleport").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_slurl_input").assertTextContains(typedSlurl)

        // Shade & unshade
        val _ = composeRule.onNodeWithTag("floater_shade_teleport").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_teleport").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_shade_teleport").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_slurl_input").assertTextContains(typedSlurl)

        // Zen toggle on & off
        composeRule.runOnIdle {
            val _ = host.layoutPackController.updateState { LpLayoutModel.setZen(it, true) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_floater_teleport").assertDoesNotExist()
        composeRule.runOnIdle {
            val _ = host.layoutPackController.updateState { LpLayoutModel.setZen(it, false) }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_slurl_input").assertTextContains(typedSlurl)

        // Close & reopen -> resets SLURL input
        val _ = composeRule.onNodeWithTag("floater_close_teleport").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            host.floatLayoutPanel("teleport", LpRect(xDp = 80, yDp = 60, widthDp = 460, heightDp = 480))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_slurl_input").assertTextContains("")
        assertTrue(
            "Reopened Teleport floater must clear typed SLURL",
            composeRule.onNodeWithTag("teleport_slurl_input")
                .fetchSemanticsNode()
                .config
                .toString()
                .contains(typedSlurl)
                .not(),
        )
    }

    @Test
    fun rapidMultiEventTitlebarDragAndResizePreserveCumulativeDeltasWithoutRecomposition() {
        val initialRect = LpRect(xDp = 120, yDp = 120, widthDp = 360, heightDp = 280)
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val emittedMoves = mutableListOf<LpRect>()
        val emittedResizes = mutableListOf<LpRect>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Intentionally keep `rect` static (never updating Compose state mid-gesture)
                    // to verify that rapid pointer events accumulate on gesture-local `runningRect`
                    // rather than overwriting each other against a stale `currentRect`.
                    FloaterWindowFrame(
                        panelId = "rapid",
                        title = "Rapid",
                        rect = initialRect,
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onTransientRectChange = { updated ->
                            if (updated.widthDp != initialRect.widthDp || updated.heightDp != initialRect.heightDp) {
                                emittedResizes += updated
                            } else {
                                emittedMoves += updated
                            }
                        },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        val step1 = Offset(30f * density, 20f * density)
        val step2 = Offset(25f * density, 15f * density)
        val step3 = Offset(20f * density, 10f * density)
        val expectedMoveDx = ((step1.x + step2.x + step3.x) / density).roundToInt()
        val expectedMoveDy = ((step1.y + step2.y + step3.y) / density).roundToInt()

        composeRule.onNodeWithTag("floater_title_rapid").performTouchInput {
            down(center)
            moveBy(step1)
            moveBy(step2)
            moveBy(step3)
            up()
        }
        composeRule.waitForIdle()

        assertTrue("Expected multiple transient move updates", emittedMoves.size >= 3)
        val finalMoved = emittedMoves.last()
        assertEquals(initialRect.xDp + expectedMoveDx, finalMoved.xDp)
        assertEquals(initialRect.yDp + expectedMoveDy, finalMoved.yDp)

        composeRule.onNodeWithTag("floater_resize_rapid").performTouchInput {
            down(center)
            moveBy(step1)
            moveBy(step2)
            moveBy(step3)
            up()
        }
        composeRule.waitForIdle()

        assertTrue("Expected multiple transient resize updates", emittedResizes.size >= 2)
        val finalResized = emittedResizes.last()
        // detectDragGestures consumes touchSlop on the first move; subsequent step2 + step3 must
        // both accumulate rather than losing step2 against stale currentRect.
        val minAdditionalW = ((step2.x + step3.x) / density).roundToInt()
        val minAdditionalH = ((step2.y + step3.y) / density).roundToInt()
        assertTrue(
            "Expected cumulative width growth >= $minAdditionalW dp, got ${finalResized.widthDp - initialRect.widthDp}",
            finalResized.widthDp >= initialRect.widthDp + minAdditionalW,
        )
        assertTrue(
            "Expected cumulative height growth >= $minAdditionalH dp, got ${finalResized.heightDp - initialRect.heightDp}",
            finalResized.heightDp >= initialRect.heightDp + minAdditionalH,
        )
    }

    @Test
    fun bottomRightBodyButtonReceivesClickWithoutResizeHandleInterception() {
        closeAllCanonicalFloaters()
        val initialRect = LpRect(xDp = 120, yDp = 100, widthDp = 400, heightDp = 320)
        host.floatLayoutPanel("inventory", initialRect)
        var bodyButtonClicks = 0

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
                        Box(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(48.dp)
                                    .audioClickable(role = Role.Button) {
                                        bodyButtonClicks += 1
                                    }
                                    .testTag("bottom_right_body_action_$panelId"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("OK")
                            }
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bottom_right_body_action_inventory").performClick()
        composeRule.waitForIdle()

        assertEquals("Bottom-right body button should receive click", 1, bodyButtonClicks)
        assertEquals(initialRect, host.layoutState.value.panels["inventory"]!!.floatRectDp)
    }

    @Test
    fun perimeterEdgeAndCornerHandlesResizeWithoutOppositeEdgeDriftAtMinimumSize() {
        closeAllCanonicalFloaters()
        val startRect = LpRect(xDp = 240, yDp = 200, widthDp = 320, heightDp = 220)
        host.floatLayoutPanel("inventory", startRect)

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

        val density = composeRule.density.density

        // Right edge grows width while anchoring left edge.
        composeRule.onNodeWithTag("floater_resize_right_inventory").performTouchInput {
            down(center)
            moveBy(Offset(24f * density, 0f))
            moveBy(Offset(40f * density, 0f))
            up()
        }
        composeRule.waitForIdle()
        val afterRight = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertEquals("Right edge resize must anchor xDp", startRect.xDp, afterRight.xDp)
        assertTrue("Right edge resize must grow widthDp", afterRight.widthDp > startRect.widthDp)

        // Bottom edge grows height while anchoring top edge.
        composeRule.onNodeWithTag("floater_resize_bottom_inventory").performTouchInput {
            down(center)
            moveBy(Offset(0f, 24f * density))
            moveBy(Offset(0f, 40f * density))
            up()
        }
        composeRule.waitForIdle()
        val afterBottom = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertEquals("Bottom edge resize must anchor yDp", afterRight.yDp, afterBottom.yDp)
        assertTrue("Bottom edge resize must grow heightDp", afterBottom.heightDp > afterRight.heightDp)

        // Left edge shrink past MIN_FLOATER_WIDTH_DP must anchor right edge without drift.
        val rightEdgeBeforeLeft = afterBottom.xDp + afterBottom.widthDp
        composeRule.onNodeWithTag("floater_resize_left_inventory").performTouchInput {
            down(center)
            moveBy(Offset(24f * density, 0f))
            moveBy(Offset(400f * density, 0f))
            up()
        }
        composeRule.waitForIdle()
        val afterLeftShrink = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertEquals(LayoutPackStateController.MIN_FLOATER_WIDTH_DP, afterLeftShrink.widthDp)
        assertEquals(
            "Left edge shrink must anchor right edge at minimum width",
            rightEdgeBeforeLeft,
            afterLeftShrink.xDp + afterLeftShrink.widthDp,
        )

        // Top edge shrink past MIN_FLOATER_HEIGHT_DP must anchor bottom edge without drift.
        val bottomEdgeBeforeTop = afterLeftShrink.yDp + afterLeftShrink.heightDp
        composeRule.onNodeWithTag("floater_resize_top_inventory").performTouchInput {
            down(center)
            moveBy(Offset(0f, 24f * density))
            moveBy(Offset(0f, 400f * density))
            up()
        }
        composeRule.waitForIdle()
        val afterTopShrink = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertEquals(LayoutPackStateController.MIN_FLOATER_HEIGHT_DP, afterTopShrink.heightDp)
        assertEquals(
            "Top edge shrink must anchor bottom edge at minimum height",
            bottomEdgeBeforeTop,
            afterTopShrink.yDp + afterTopShrink.heightDp,
        )

        // Top-left corner expands west & north while anchoring bottom-right corner.
        val rightEdgeBeforeTopLeft = afterTopShrink.xDp + afterTopShrink.widthDp
        val bottomEdgeBeforeTopLeft = afterTopShrink.yDp + afterTopShrink.heightDp
        composeRule.onNodeWithTag("floater_resize_top_left_inventory").performTouchInput {
            down(center)
            moveBy(Offset(-24f * density, -24f * density))
            moveBy(Offset(-40f * density, -40f * density))
            up()
        }
        composeRule.waitForIdle()
        val afterTopLeft = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertTrue("Top-left resize must move xDp left", afterTopLeft.xDp < afterTopShrink.xDp)
        assertTrue("Top-left resize must move yDp up", afterTopLeft.yDp < afterTopShrink.yDp)
        assertEquals(rightEdgeBeforeTopLeft, afterTopLeft.xDp + afterTopLeft.widthDp)
        assertEquals(bottomEdgeBeforeTopLeft, afterTopLeft.yDp + afterTopLeft.heightDp)
    }

    @Test
    fun perimeterResizeLayerRegistersSingleSystemGestureExclusionOnBottomRightHandleOnly() {
        var hostView: View? = null
        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "excl",
                        title = "Exclusion",
                        rect = LpRect(xDp = 1094, yDp = 48, widthDp = 346, heightDp = 400),
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val resizeNode = composeRule.onNodeWithTag("floater_resize_excl")
        val _ = resizeNode.assertIsDisplayed()
        val resizeBounds = resizeNode.getUnclippedBoundsInRoot()

        val exclusionRects = view.systemGestureExclusionRects
        assertEquals(
            "Only the compact bottom-right corner handle should register systemGestureExclusion",
            1,
            exclusionRects.size,
        )
        val rect = exclusionRects.single()
        assertTrue(abs(rect.width() - resizeBounds.width.value * density) <= 2f)
        assertTrue(abs(rect.height() - resizeBounds.height.value * density) <= 2f)
        assertTrue(rect.height() / density <= 200f)
    }

    @Test
    fun titlebarCloseButtonUpperCornersReceiveClicksInStandardAndMacAquaThemes() {
        var standardCloseClicks = 0
        var macAquaCloseClicks = 0
        var standardRectChanges = 0
        var macAquaRectChanges = 0

        composeRule.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    FloaterWindowFrame(
                        panelId = "std_close",
                        title = "Standard",
                        rect = LpRect(xDp = 80, yDp = 80, widthDp = 360, heightDp = 280),
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { standardRectChanges += 1 },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = { standardCloseClicks += 1 },
                    ) {
                        Text("Standard Body")
                    }
                }
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("mac_aqua"),
                ) {
                    FloaterWindowFrame(
                        panelId = "aqua_close",
                        title = "Mac Aqua",
                        rect = LpRect(xDp = 520, yDp = 80, widthDp = 360, heightDp = 280),
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 2,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { macAquaRectChanges += 1 },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = { macAquaCloseClicks += 1 },
                    ) {
                        Text("Aqua Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        val insetPx = 2f * density

        // Tap upper-right and upper-left corners of standard FloaterCaptionButton close target.
        composeRule.onNodeWithTag("floater_close_std_close").performTouchInput {
            click(Offset(right - insetPx, top + insetPx))
        }
        composeRule.onNodeWithTag("floater_close_std_close").performTouchInput {
            click(Offset(left + insetPx, top + insetPx))
        }
        composeRule.waitForIdle()

        assertEquals(
            "Upper corners of standard floater close button must fire onClose without resize interception",
            2,
            standardCloseClicks,
        )
        assertEquals("Clicking standard close button corners must not trigger resize", 0, standardRectChanges)

        // Tap upper-left and upper-right corners of Mac Aqua traffic-light close target.
        composeRule.onNodeWithTag("floater_close_aqua_close").performTouchInput {
            click(Offset(left + insetPx, top + insetPx))
        }
        composeRule.onNodeWithTag("floater_close_aqua_close").performTouchInput {
            click(Offset(right - insetPx, top + insetPx))
        }
        composeRule.waitForIdle()

        assertEquals(
            "Upper corners of Mac Aqua floater close button must fire onClose without resize interception",
            2,
            macAquaCloseClicks,
        )
        assertEquals("Clicking Mac Aqua close button corners must not trigger resize", 0, macAquaRectChanges)
    }

    @Test
    fun perimeterResizeHandlesMapAllEightEdgesToDirectionalPointerIcons() {
        val expectedTypes = mapOf(
            FloaterResizeEdge.LEFT to AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW,
            FloaterResizeEdge.RIGHT to AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW,
            FloaterResizeEdge.TOP to AndroidPointerIcon.TYPE_VERTICAL_DOUBLE_ARROW,
            FloaterResizeEdge.BOTTOM to AndroidPointerIcon.TYPE_VERTICAL_DOUBLE_ARROW,
            FloaterResizeEdge.TOP_LEFT to AndroidPointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW,
            FloaterResizeEdge.BOTTOM_RIGHT to AndroidPointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW,
            FloaterResizeEdge.TOP_RIGHT to AndroidPointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW,
            FloaterResizeEdge.BOTTOM_LEFT to AndroidPointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW,
        )
        assertEquals(FloaterResizeEdge.entries.size, expectedTypes.size)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "cursors",
                        title = "Cursors",
                        rect = LpRect(xDp = 120, yDp = 100, widthDp = 360, heightDp = 280),
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (edge in FloaterResizeEdge.entries) {
            val expectedType = requireNotNull(expectedTypes[edge])
            assertEquals("FloaterResizeEdge.$edge pointerIconType mismatch", expectedType, edge.pointerIconType)
            val tag = "${edge.testTagPrefix}cursors"
            assertEquals(
                "$tag must attach directional PointerIcon($expectedType)",
                listOf(PointerIcon(expectedType)),
                pointerHoverIconsForTag(tag),
            )
        }
        assertEquals(
            "Titlebar drag cursor must remain PointerIcon.Hand",
            listOf(PointerIcon.Hand),
            pointerHoverIconsForTag("floater_titlebar_cursors"),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun floaterCaptionButtonsExposeHandCursorHoverPressAndRespectDisabledState() {
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "caption_fx",
                        title = "Caption FX",
                        rect = LpRect(xDp = 120, yDp = 100, widthDp = 420, heightDp = 280),
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                    // Render disabled FloaterCaptionButton outside the hoverable titlebar so
                    // parent titlebar hover does not bleed through its disabled alpha.
                    val disabledChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = true,
                        isShaded = false,
                    )
                    FloaterCaptionButton(
                        chrome = disabledChrome,
                        icon = LinkpointIcons.Action.Add,
                        contentDescription = "Disabled extra",
                        enabled = false,
                        chromeTestTag = "floater_disabled_extra_chrome",
                        onClick = {},
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .testTag("floater_disabled_extra"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val enabledPairs = listOf(
            "floater_shade_caption_fx" to "floater_shade_chrome_caption_fx",
            "floater_minimise_caption_fx" to "floater_minimise_chrome_caption_fx",
            "floater_close_caption_fx" to "floater_close_chrome_caption_fx",
        )
        for ((targetTag, chromeTag) in enabledPairs) {
            assertEquals(
                "$targetTag must attach PointerIcon.Hand",
                listOf(PointerIcon.Hand),
                pointerHoverIconsForTag(targetTag),
            )
            val before = captureNodeBitmap(rootView, chromeTag, useUnmergedTree = true)
            composeRule.onNodeWithTag(targetTag).performMouseInput { enter(center) }
            composeRule.waitForIdle()
            val hovered = captureNodeBitmap(rootView, chromeTag, useUnmergedTree = true)
            assertTrue(
                "Expected visible hover overlay on $chromeTag",
                before.diffPixelCount(hovered) > 0,
            )
            composeRule.onNodeWithTag(targetTag).performMouseInput { exit() }
            composeRule.waitForIdle()
            val afterExit = captureNodeBitmap(rootView, chromeTag, useUnmergedTree = true)
            assertEquals(
                "Expected $chromeTag to reset after hover exit",
                0,
                before.diffPixelCount(afterExit),
            )

            composeRule.onNodeWithTag(targetTag).performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressed = captureNodeBitmap(rootView, chromeTag, useUnmergedTree = true)
            assertTrue(
                "Expected visible press overlay on $chromeTag in non-bevel pack",
                before.diffPixelCount(pressed) > 0,
            )
            composeRule.onNodeWithTag(targetTag).performTouchInput { cancel() }
            composeRule.waitForIdle()
        }

        // Disabled FloaterCaptionButton must suppress PointerIcon.Hand, hover, and press.
        assertEquals(
            "Disabled caption button must not attach PointerIcon.Hand",
            emptyList<PointerIcon>(),
            pointerHoverIconsForTag("floater_disabled_extra"),
        )
        val disabledBefore = captureNodeBitmap(rootView, "floater_disabled_extra_chrome", useUnmergedTree = true)
        composeRule.onNodeWithTag("floater_disabled_extra").performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val disabledHovered = captureNodeBitmap(rootView, "floater_disabled_extra_chrome", useUnmergedTree = true)
        assertEquals(
            "Disabled caption button must stay visually inert on hover",
            0,
            disabledBefore.diffPixelCount(disabledHovered),
        )
        composeRule.onNodeWithTag("floater_disabled_extra").performMouseInput { exit() }
        composeRule.onNodeWithTag("floater_disabled_extra").performTouchInput { down(center) }
        composeRule.waitForIdle()
        val disabledPressed = captureNodeBitmap(rootView, "floater_disabled_extra_chrome", useUnmergedTree = true)
        assertEquals(
            "Disabled caption button must stay visually inert on press",
            0,
            disabledBefore.diffPixelCount(disabledPressed),
        )
        composeRule.onNodeWithTag("floater_disabled_extra").performTouchInput { cancel() }
        composeRule.waitForIdle()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun macAquaTrafficLightsAndCameraHudCloseExposeHandCursorHoverAndPressFeedback() {
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("mac_aqua"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "aqua_fx",
                        title = "Aqua FX",
                        rect = LpRect(xDp = 80, yDp = 80, widthDp = 380, heightDp = 260),
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val orbPairs = listOf(
            "floater_close_aqua_fx" to "floater_close_chrome_aqua_fx",
            "floater_minimise_aqua_fx" to "floater_minimise_chrome_aqua_fx",
            "floater_shade_aqua_fx" to "floater_shade_chrome_aqua_fx",
            "desktop_camera_hud_close" to "desktop_camera_hud_close_orb",
        )
        for ((targetTag, orbTag) in orbPairs) {
            assertEquals(
                "$targetTag must attach PointerIcon.Hand",
                listOf(PointerIcon.Hand),
                pointerHoverIconsForTag(targetTag),
            )
            val before = captureNodeBitmap(rootView, orbTag, useUnmergedTree = true)
            composeRule.onNodeWithTag(targetTag).performMouseInput { enter(center) }
            composeRule.waitForIdle()
            val hovered = captureNodeBitmap(rootView, orbTag, useUnmergedTree = true)
            assertTrue(
                "Expected visible hover overlay on Mac Aqua orb $orbTag",
                before.diffPixelCount(hovered) > 0,
            )
            composeRule.onNodeWithTag(targetTag).performMouseInput { exit() }
            composeRule.waitForIdle()
            val afterExit = captureNodeBitmap(rootView, orbTag, useUnmergedTree = true)
            assertEquals(
                "Expected Mac Aqua orb $orbTag to reset after hover exit",
                0,
                before.diffPixelCount(afterExit),
            )

            composeRule.onNodeWithTag(targetTag).performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressed = captureNodeBitmap(rootView, orbTag, useUnmergedTree = true)
            assertTrue(
                "Expected visible press overlay on Mac Aqua orb $orbTag",
                before.diffPixelCount(pressed) > 0,
            )
            composeRule.onNodeWithTag(targetTag).performTouchInput { cancel() }
            composeRule.waitForIdle()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun win95StartAndSayControlsExposeHandCursorHoverAndDynamicBevelPolarity() {
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("win95"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(modifier = Modifier.size(width = 1024.dp, height = 160.dp)) {
                    DesktopTaskbar(
                        state = ShellChromeState(
                            title = "Ahern",
                            subtitle = "Resident",
                            balance = "L$ 2,500",
                            isWide = true,
                            isCompactHeight = false,
                            snack = SnackbarHostState(),
                            host = host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = LocalLinkpointLayout.current,
                            look = LocalLinkpointLook.current,
                            telemetry = ShellTelemetrySummary(
                                fps = 60,
                                simStatus = "SIM OK",
                                regionName = "Ahern",
                                regionMaturity = "G",
                                connectionState = ConnectionState.CONNECTED,
                            ),
                            desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                            splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        for (tag in listOf("win95_start_button", "desktop_taskbar_chat_say")) {
            assertEquals(
                "$tag must attach PointerIcon.Hand",
                listOf(PointerIcon.Hand),
                pointerHoverIconsForTag(tag),
            )
            val rest = captureNodeBitmap(rootView, tag)
            composeRule.onNodeWithTag(tag).performMouseInput { enter(center) }
            composeRule.waitForIdle()
            val hovered = captureNodeBitmap(rootView, tag)
            assertTrue(
                "Expected visible hover overlay on $tag",
                rest.diffPixelCount(hovered) > 0,
            )
            composeRule.onNodeWithTag(tag).performMouseInput { exit() }
            composeRule.waitForIdle()
            val afterExit = captureNodeBitmap(rootView, tag)
            assertEquals(
                "Expected $tag to reset after hover exit",
                0,
                rest.diffPixelCount(afterExit),
            )

            // Verify raised bevel at rest flips to sunken/pressed bevel while pressed.
            val restTopLum = rest.edgeLuminance(topEdge = true)
            val restBottomLum = rest.edgeLuminance(topEdge = false)
            assertTrue(
                "Expected raised bevel at rest on $tag (top=$restTopLum, bottom=$restBottomLum)",
                restTopLum > restBottomLum,
            )

            composeRule.onNodeWithTag(tag).performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressed = captureNodeBitmap(rootView, tag)
            val pressedTopLum = pressed.edgeLuminance(topEdge = true)
            val pressedBottomLum = pressed.edgeLuminance(topEdge = false)
            assertTrue(
                "Expected sunken/pressed bevel polarity on $tag while pressed (top=$pressedTopLum, bottom=$pressedBottomLum)",
                pressedTopLum < pressedBottomLum,
            )
            composeRule.onNodeWithTag(tag).performTouchInput { cancel() }
            composeRule.waitForIdle()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun frutigerAeroStartOrbExposesHandCursorHoverAndPressFeedback() {
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("ocean"),
                layout = LayoutPacks.byKey("frutiger_aero"),
            ) {
                Box(modifier = Modifier.size(120.dp), contentAlignment = Alignment.Center) {
                    FrutigerAeroStartOrb(
                        selected = false,
                        glassEnabled = true,
                        rimWidth = 1.dp,
                        onClick = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val tag = "aero_start_orb_button"
        assertEquals(
            "$tag must attach PointerIcon.Hand",
            listOf(PointerIcon.Hand),
            pointerHoverIconsForTag(tag),
        )
        val rest = captureNodeBitmap(rootView, tag)
        composeRule.onNodeWithTag(tag).performMouseInput { enter(center) }
        composeRule.waitForIdle()
        val hovered = captureNodeBitmap(rootView, tag)
        assertTrue(
            "Expected visible hover overlay on $tag",
            rest.diffPixelCount(hovered) > 0,
        )
        composeRule.onNodeWithTag(tag).performMouseInput { exit() }
        composeRule.waitForIdle()
        val afterExit = captureNodeBitmap(rootView, tag)
        assertEquals(
            "Expected $tag to reset after hover exit",
            0,
            rest.diffPixelCount(afterExit),
        )

        composeRule.onNodeWithTag(tag).performTouchInput { down(center) }
        composeRule.waitForIdle()
        val pressed = captureNodeBitmap(rootView, tag)
        assertTrue(
            "Expected visible press overlay on $tag",
            rest.diffPixelCount(pressed) > 0,
        )
        composeRule.onNodeWithTag(tag).performTouchInput { cancel() }
        composeRule.waitForIdle()
    }

    @Test
    fun flushViewportEdgeFloatersRemainResizableFromExposedInwardStraddlingLips() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        var currentRect by mutableStateOf(LpRect(xDp = 0, yDp = 0, widthDp = 360, heightDp = 280))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(
                    modifier = Modifier
                        .size(DESKTOP_WIDTH_DP.dp, DESKTOP_HEIGHT_DP.dp)
                        .clipToBounds()
                        .testTag("clipped_viewport"),
                ) {
                    FloaterWindowFrame(
                        panelId = "flush",
                        title = "Flush",
                        rect = currentRect,
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { currentRect = it },
                        onTransientRectChange = { currentRect = it },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        val viewportNode = composeRule.onNodeWithTag("clipped_viewport")

        // 1. Flush at x = 0, y = 0: drag inward LEFT lip (x = 2dp, mid-height) rightward.
        viewportNode.performTouchInput {
            down(Offset(2f * density, 140f * density))
            moveBy(Offset(24f * density, 0f))
            moveBy(Offset(40f * density, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Flush LEFT inward lip must shrink width by moving xDp right", currentRect.xDp > 0)
        assertEquals("Flush LEFT resize must anchor right edge", 360, currentRect.xDp + currentRect.widthDp)

        // 2. Flush at y = 0: drag inward TOP lip (center X, y = 1dp) downward.
        val topAnchorBottom = currentRect.yDp + currentRect.heightDp
        viewportNode.performTouchInput {
            down(Offset((currentRect.xDp + currentRect.widthDp / 2f) * density, 1f * density))
            moveBy(Offset(0f, 24f * density))
            moveBy(Offset(0f, 40f * density))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Flush TOP inward lip must shrink height by moving yDp down", currentRect.yDp > 0)
        assertEquals("Flush TOP resize must anchor bottom edge", topAnchorBottom, currentRect.yDp + currentRect.heightDp)

        // 3. Flush at x = 0, y = 0: drag inward TOP_LEFT top lip (x = 4dp, y = 1dp) down-right.
        composeRule.runOnIdle {
            currentRect = LpRect(xDp = 0, yDp = 0, widthDp = 360, heightDp = 280)
        }
        composeRule.waitForIdle()
        viewportNode.performTouchInput {
            down(Offset(4f * density, 1f * density))
            moveBy(Offset(24f * density, 24f * density))
            moveBy(Offset(32f * density, 32f * density))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Flush TOP_LEFT top lip must move xDp right", currentRect.xDp > 0)
        assertTrue("Flush TOP_LEFT top lip must move yDp down", currentRect.yDp > 0)
        assertEquals(360, currentRect.xDp + currentRect.widthDp)
        assertEquals(280, currentRect.yDp + currentRect.heightDp)

        // 4. Flush at x = 0, y = 0: drag inward TOP_LEFT side arm (x = 2dp, y = 8dp) down-right.
        composeRule.runOnIdle {
            currentRect = LpRect(xDp = 0, yDp = 0, widthDp = 360, heightDp = 280)
        }
        composeRule.waitForIdle()
        viewportNode.performTouchInput {
            down(Offset(2f * density, 8f * density))
            moveBy(Offset(24f * density, 24f * density))
            moveBy(Offset(32f * density, 32f * density))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Flush TOP_LEFT side arm must move xDp right", currentRect.xDp > 0)
        assertTrue("Flush TOP_LEFT side arm must move yDp down", currentRect.yDp > 0)
        assertEquals(360, currentRect.xDp + currentRect.widthDp)
        assertEquals(280, currentRect.yDp + currentRect.heightDp)

        // 5. Flush at right = viewport.width, bottom = viewport.height: drag RIGHT, BOTTOM, and BOTTOM_RIGHT.
        val dockedRightX = DESKTOP_WIDTH_DP - 360
        val dockedBottomY = DESKTOP_HEIGHT_DP - 280
        composeRule.runOnIdle {
            currentRect = LpRect(xDp = dockedRightX, yDp = dockedBottomY, widthDp = 360, heightDp = 280)
        }
        composeRule.waitForIdle()

        // RIGHT inward lip (x = viewport.width - 2dp, mid-height) dragged left.
        viewportNode.performTouchInput {
            down(Offset((DESKTOP_WIDTH_DP - 2f) * density, (dockedBottomY + 140f) * density))
            moveBy(Offset(-24f * density, 0f))
            moveBy(Offset(-40f * density, 0f))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Flush RIGHT resize must anchor xDp", dockedRightX, currentRect.xDp)
        assertTrue("Flush RIGHT inward lip must shrink widthDp", currentRect.widthDp < 360)

        // BOTTOM inward lip (center X, y = viewport.height - 2dp) dragged up.
        viewportNode.performTouchInput {
            down(Offset((currentRect.xDp + currentRect.widthDp / 2f) * density, (DESKTOP_HEIGHT_DP - 2f) * density))
            moveBy(Offset(0f, -24f * density))
            moveBy(Offset(0f, -40f * density))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Flush BOTTOM resize must anchor yDp", dockedBottomY, currentRect.yDp)
        assertTrue("Flush BOTTOM inward lip must shrink heightDp", currentRect.heightDp < 280)

        // BOTTOM_RIGHT inward lip (viewport.width - 6dp, viewport.height - 6dp) dragged up-left.
        composeRule.runOnIdle {
            currentRect = LpRect(xDp = dockedRightX, yDp = dockedBottomY, widthDp = 360, heightDp = 280)
        }
        composeRule.waitForIdle()
        viewportNode.performTouchInput {
            down(Offset((DESKTOP_WIDTH_DP - 6f) * density, (DESKTOP_HEIGHT_DP - 6f) * density))
            moveBy(Offset(-24f * density, -24f * density))
            moveBy(Offset(-32f * density, -32f * density))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(dockedRightX, currentRect.xDp)
        assertEquals(dockedBottomY, currentRect.yDp)
        assertTrue("Flush BOTTOM_RIGHT must shrink widthDp", currentRect.widthDp < 360)
        assertTrue("Flush BOTTOM_RIGHT must shrink heightDp", currentRect.heightDp < 280)

        // 6. Flush at right = viewport.width, y = 0: drag TOP_RIGHT inward lip down-left.
        composeRule.runOnIdle {
            currentRect = LpRect(xDp = dockedRightX, yDp = 0, widthDp = 360, heightDp = 280)
        }
        composeRule.waitForIdle()
        viewportNode.performTouchInput {
            down(Offset((DESKTOP_WIDTH_DP - 6f) * density, 1f * density))
            moveBy(Offset(-24f * density, 24f * density))
            moveBy(Offset(-32f * density, 32f * density))
            up()
        }
        composeRule.waitForIdle()
        assertEquals("Flush TOP_RIGHT must anchor xDp", dockedRightX, currentRect.xDp)
        assertTrue("Flush TOP_RIGHT must shrink widthDp", currentRect.widthDp < 360)
        assertTrue("Flush TOP_RIGHT must move yDp down", currentRect.yDp > 0)
        assertEquals("Flush TOP_RIGHT must anchor bottom edge", 280, currentRect.yDp + currentRect.heightDp)

        // 7. Flush at x = 0, bottom = viewport.height: drag BOTTOM_LEFT inward lip up-right.
        composeRule.runOnIdle {
            currentRect = LpRect(xDp = 0, yDp = dockedBottomY, widthDp = 360, heightDp = 280)
        }
        composeRule.waitForIdle()
        viewportNode.performTouchInput {
            down(Offset(6f * density, (DESKTOP_HEIGHT_DP - 6f) * density))
            moveBy(Offset(24f * density, -24f * density))
            moveBy(Offset(32f * density, -32f * density))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Flush BOTTOM_LEFT must move xDp right", currentRect.xDp > 0)
        assertEquals("Flush BOTTOM_LEFT must anchor right edge", 360, currentRect.xDp + currentRect.widthDp)
        assertEquals("Flush BOTTOM_LEFT must anchor yDp", dockedBottomY, currentRect.yDp)
        assertTrue("Flush BOTTOM_LEFT must shrink heightDp", currentRect.heightDp < 280)
    }

    @Test
    fun straddlingResizeBordersAndUnifiedSixteenDpCornersEliminateBottomRightDeadZone() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val initialRect = LpRect(xDp = 200, yDp = 160, widthDp = 360, heightDp = 280)
        var currentRect by mutableStateOf(initialRect)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "straddle",
                        title = "Straddle",
                        rect = currentRect,
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { currentRect = it },
                        onTransientRectChange = { currentRect = it },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val leftBounds = composeRule.onNodeWithTag("floater_resize_left_straddle").getUnclippedBoundsInRoot()
        val rightBounds = composeRule.onNodeWithTag("floater_resize_right_straddle").getUnclippedBoundsInRoot()
        val topBounds = composeRule.onNodeWithTag("floater_resize_top_straddle").getUnclippedBoundsInRoot()
        val bottomBounds = composeRule.onNodeWithTag("floater_resize_bottom_straddle").getUnclippedBoundsInRoot()
        val topLeftBounds = composeRule.onNodeWithTag("floater_resize_top_left_straddle").getUnclippedBoundsInRoot()
        val topRightBounds = composeRule.onNodeWithTag("floater_resize_top_right_straddle").getUnclippedBoundsInRoot()
        val bottomLeftBounds = composeRule.onNodeWithTag("floater_resize_bottom_left_straddle").getUnclippedBoundsInRoot()
        val bottomRightBounds = composeRule.onNodeWithTag("floater_resize_straddle").getUnclippedBoundsInRoot()

        // LEFT/RIGHT/BOTTOM straddle 4dp out / 4dp in (8dp total).
        assertEquals(196f, leftBounds.left.value, 1f)
        assertEquals(204f, leftBounds.right.value, 1f)
        assertEquals(556f, rightBounds.left.value, 1f)
        assertEquals(564f, rightBounds.right.value, 1f)
        assertEquals(436f, bottomBounds.top.value, 1f)
        assertEquals(444f, bottomBounds.bottom.value, 1f)

        // TOP straddles 4dp out / 2dp in (6dp total) to stay clear of caption buttons.
        assertEquals(156f, topBounds.top.value, 1f)
        assertEquals(162f, topBounds.bottom.value, 1f)

        // Secondary corners span 16dp along the straddling perimeter; Polished (16dp bottom radius)
        // expands the primary bottom-right corner to keep the 12dp grip inside the rounded arc.
        val expectedBottomRightSize = floaterPrimaryResizeCornerSize(16.dp).value
        assertEquals(16f, topLeftBounds.width.value, 1f)
        assertEquals(6f, topLeftBounds.height.value, 1f)
        assertEquals(16f, topRightBounds.width.value, 1f)
        assertEquals(6f, topRightBounds.height.value, 1f)
        assertEquals(16f, bottomLeftBounds.width.value, 1f)
        assertEquals(16f, bottomLeftBounds.height.value, 1f)
        assertEquals(expectedBottomRightSize, bottomRightBounds.width.value, 1f)
        assertEquals(expectedBottomRightSize, bottomRightBounds.height.value, 1f)

        // Unified BOTTOM_RIGHT handle extends 4dp outside the inner frame (560, 440) -> (564, 444).
        assertEquals(564f - expectedBottomRightSize, bottomRightBounds.left.value, 1f)
        assertEquals(564f, bottomRightBounds.right.value, 1f)
        assertEquals(444f - expectedBottomRightSize, bottomRightBounds.top.value, 1f)
        assertEquals(444f, bottomRightBounds.bottom.value, 1f)

        // Dragging from the outer 4dp corner (562dp, 442dp — 2dp outside the inner frame) must resize with no dead zone.
        val density = composeRule.density.density
        composeRule.onRoot().performTouchInput {
            down(Offset(562f * density, 442f * density))
            moveBy(Offset(24f * density, 24f * density))
            moveBy(Offset(32f * density, 32f * density))
            up()
        }
        composeRule.waitForIdle()
        assertTrue(
            "Outer 4dp BOTTOM_RIGHT corner must resize width without a dead zone",
            currentRect.widthDp > initialRect.widthDp,
        )
        assertTrue(
            "Outer 4dp BOTTOM_RIGHT corner must resize height without a dead zone",
            currentRect.heightDp > initialRect.heightDp,
        )
    }

    @Test
    fun shadedFloaterKeepsZeroOutsetAndOmitsAllResizeHandles() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val rect = LpRect(xDp = 120, yDp = 96, widthDp = 360, heightDp = 280)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "shaded_zero",
                        title = "Shaded",
                        rect = rect,
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = true,
                        shaded = true,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val floaterBounds = composeRule.onNodeWithTag("desktop_floater_shaded_zero").getUnclippedBoundsInRoot()
        assertEquals(rect.xDp.toFloat(), floaterBounds.left.value, 1f)
        assertEquals(rect.yDp.toFloat(), floaterBounds.top.value, 1f)
        assertEquals(rect.widthDp.toFloat(), floaterBounds.width.value, 1f)

        for (edge in FloaterResizeEdge.entries) {
            composeRule.onNodeWithTag("${edge.testTagPrefix}shaded_zero").assertDoesNotExist()
        }
    }

    @Test
    fun titlebarIgnoresSecondaryAndTertiaryMouseButtonsWhilePrimaryAndTouchWork() {
        closeAllCanonicalFloaters()
        val startRect = LpRect(xDp = 240, yDp = 200, widthDp = 320, heightDp = 220)
        host.floatLayoutPanel("inventory", startRect)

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

        val density = composeRule.density.density

        // Secondary and tertiary drags on the title strip must not move the floater.
        for (button in listOf(MouseButton.Secondary, MouseButton.Tertiary)) {
            composeRule.onNodeWithTag("floater_title_inventory").performMouseInput {
                moveTo(center)
                press(button)
                moveBy(Offset(24f * density, 16f * density))
                moveBy(Offset(48f * density, 32f * density))
                release(button)
            }
            composeRule.waitForIdle()
            assertEquals(
                "$button drag on titlebar must not change floatRectDp",
                startRect,
                host.layoutState.value.panels["inventory"]!!.floatRectDp,
            )
            val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()
        }

        // Secondary and tertiary double-clicks on the title strip must not toggle shade.
        for (button in listOf(MouseButton.Secondary, MouseButton.Tertiary)) {
            composeRule.onNodeWithTag("floater_title_inventory").performMouseInput {
                click(center, button)
                advanceEventTime(50L)
                click(center, button)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()
        }

        // A secondary click between two primary clicks resets the double-click timer.
        composeRule.onNodeWithTag("floater_title_inventory").performMouseInput {
            click(center, MouseButton.Primary)
            advanceEventTime(40L)
            click(center, MouseButton.Secondary)
            advanceEventTime(40L)
            click(center, MouseButton.Primary)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()

        // Advance past double-tap timeout before testing primary drag and double-click.
        composeRule.onNodeWithTag("floater_title_inventory").performMouseInput {
            advanceEventTime(1000L)
            moveTo(center)
            press(MouseButton.Primary)
            moveBy(Offset(24f * density, 16f * density))
            moveBy(Offset(40f * density, 24f * density))
            release(MouseButton.Primary)
        }
        composeRule.waitForIdle()
        val afterPrimaryDrag = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertTrue("Primary mouse drag must move xDp", afterPrimaryDrag.xDp > startRect.xDp)
        assertTrue("Primary mouse drag must move yDp", afterPrimaryDrag.yDp > startRect.yDp)

        // Primary double-click toggles shade on and off.
        composeRule.onNodeWithTag("floater_title_inventory").performMouseInput {
            advanceEventTime(1000L)
            click(center, MouseButton.Primary)
            advanceEventTime(50L)
            click(center, MouseButton.Primary)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_inventory").assertDoesNotExist()

        composeRule.onNodeWithTag("floater_title_inventory").performMouseInput {
            advanceEventTime(1000L)
            click(center, MouseButton.Primary)
            advanceEventTime(50L)
            click(center, MouseButton.Primary)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()

        // Touch drag on the title strip still moves the floater.
        composeRule.onNodeWithTag("floater_title_inventory").performTouchInput {
            down(center)
            moveBy(Offset(24f * density, 16f * density))
            moveBy(Offset(32f * density, 24f * density))
            up()
        }
        composeRule.waitForIdle()
        val afterTouchDrag = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertTrue("Touch drag must move xDp", afterTouchDrag.xDp > afterPrimaryDrag.xDp)
        assertTrue("Touch drag must move yDp", afterTouchDrag.yDp > afterPrimaryDrag.yDp)
    }

    @Test
    fun perimeterResizeHandlesIgnoreSecondaryAndTertiaryMouseButtonsWhilePrimaryAndTouchWork() {
        closeAllCanonicalFloaters()
        val startRect = LpRect(xDp = 240, yDp = 200, widthDp = 320, heightDp = 220)
        host.floatLayoutPanel("inventory", startRect)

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

        val density = composeRule.density.density
        val resizeHandleTags = listOf(
            "floater_resize_right_inventory",
            "floater_resize_bottom_inventory",
            "floater_resize_inventory",
            "floater_resize_top_left_inventory",
        )

        for (tag in resizeHandleTags) {
            for (button in listOf(MouseButton.Secondary, MouseButton.Tertiary)) {
                composeRule.onNodeWithTag(tag).performMouseInput {
                    moveTo(center)
                    press(button)
                    moveBy(Offset(24f * density, 24f * density))
                    moveBy(Offset(48f * density, 48f * density))
                    release(button)
                }
                composeRule.waitForIdle()
                assertEquals(
                    "$button drag on $tag must not resize floater",
                    startRect,
                    host.layoutState.value.panels["inventory"]!!.floatRectDp,
                )
            }
        }

        // Primary mouse drag on the right edge resizes width.
        composeRule.onNodeWithTag("floater_resize_right_inventory").performMouseInput {
            moveTo(center)
            press(MouseButton.Primary)
            moveBy(Offset(24f * density, 0f))
            moveBy(Offset(40f * density, 0f))
            release(MouseButton.Primary)
        }
        composeRule.waitForIdle()
        val afterPrimaryMouse = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertEquals("Primary right-edge mouse resize must anchor xDp", startRect.xDp, afterPrimaryMouse.xDp)
        assertTrue("Primary right-edge mouse resize must grow widthDp", afterPrimaryMouse.widthDp > startRect.widthDp)

        // Touch drag on the bottom edge still resizes height.
        composeRule.onNodeWithTag("floater_resize_bottom_inventory").performTouchInput {
            down(center)
            moveBy(Offset(0f, 24f * density))
            moveBy(Offset(0f, 40f * density))
            up()
        }
        composeRule.waitForIdle()
        val afterTouch = host.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertEquals("Bottom-edge touch resize must anchor yDp", afterPrimaryMouse.yDp, afterTouch.yDp)
        assertTrue("Bottom-edge touch resize must grow heightDp", afterTouch.heightDp > afterPrimaryMouse.heightDp)
    }

    @Test
    fun rejectedNonPrimaryMousePressOnResizeHandleDoesNotLeakToViewport() {
        var leakedDownCount = 0
        var focusCount = 0
        var rectChanges = 0
        val startRect = LpRect(xDp = 240, yDp = 200, widthDp = 320, heightDp = 220)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (!down.isConsumed) {
                                        leakedDownCount += 1
                                    }
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.changes.none { it.pressed }) break
                                    }
                                }
                            },
                    )
                    FloaterWindowFrame(
                        panelId = "rim_guard",
                        title = "Rim Guard",
                        rect = startRect,
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = false,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = { focusCount += 1 },
                        onRectChange = { rectChanges += 1 },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        for (button in listOf(MouseButton.Secondary, MouseButton.Tertiary)) {
            composeRule.onNodeWithTag("floater_resize_right_rim_guard").performMouseInput {
                moveTo(centerRight - Offset(1f, 0f))
                press(button)
                moveBy(Offset(20f * density, 0f))
                release(button)
            }
            composeRule.waitForIdle()
        }

        assertEquals("Non-primary press on outer resize rim must not leak unconsumed to viewport", 0, leakedDownCount)
        assertEquals("Non-primary press on outer resize rim must not focus floater", 0, focusCount)
        assertEquals("Non-primary drag on outer resize rim must not change floater rect", 0, rectChanges)
    }

    @Test
    fun shortPrimaryClickOnOuterResizeRimFocusesAndConsumesWithoutLeakingOrResizing() {
        var leakedDownCount = 0
        var leakedUpCount = 0
        var focusCount = 0
        var rectChanges = 0
        var transientRectChanges = 0
        var rectCommits = 0
        val startRect = LpRect(xDp = 240, yDp = 200, widthDp = 320, heightDp = 220)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (!down.isConsumed) {
                                        leakedDownCount += 1
                                    }
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.changes.none { it.pressed }) {
                                            if (event.changes.any { !it.isConsumed }) {
                                                leakedUpCount += 1
                                            }
                                            break
                                        }
                                    }
                                }
                            },
                    )
                    FloaterWindowFrame(
                        panelId = "rim_click",
                        title = "Rim Click",
                        rect = startRect,
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = false,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = { focusCount += 1 },
                        onRectChange = { rectChanges += 1 },
                        onTransientRectChange = { transientRectChanges += 1 },
                        onRectCommit = { rectCommits += 1 },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floater_resize_right_rim_click").performMouseInput {
            moveTo(centerRight - Offset(1f, 0f))
            press(MouseButton.Primary)
            release(MouseButton.Primary)
        }
        composeRule.waitForIdle()

        val focusAfterMouseClick = focusCount
        assertTrue("Short primary mouse click on outer resize rim must invoke onFocus", focusAfterMouseClick >= 1)

        composeRule.onNodeWithTag("floater_resize_bottom_rim_click").performTouchInput {
            down(bottomCenter - Offset(0f, 1f))
            up()
        }
        composeRule.waitForIdle()

        assertTrue("Short touch tap on outer resize rim must invoke onFocus", focusCount > focusAfterMouseClick)
        assertEquals("Short primary click on outer resize rim must not leak down to viewport", 0, leakedDownCount)
        assertEquals("Short primary click on outer resize rim must not leak release to viewport", 0, leakedUpCount)
        assertEquals("Short primary click on outer resize rim must not invoke onRectChange", 0, rectChanges)
        assertEquals("Short primary click on outer resize rim must not invoke onTransientRectChange", 0, transientRectChanges)
        assertEquals("Short primary click on outer resize rim must not invoke onRectCommit", 0, rectCommits)
    }

    @Test
    fun captionButtonPressAndDragCancellationDoesNotMoveFloater() {
        closeAllCanonicalFloaters()
        val startRect = LpRect(xDp = 240, yDp = 200, widthDp = 420, heightDp = 260)
        host.floatLayoutPanel("inventory", startRect)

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

        val density = composeRule.density.density
        val buttonTags = listOf(
            "floater_inventory_new_window",
            "floater_geometry_inventory",
            "floater_shade_inventory",
            "floater_minimise_inventory",
            "floater_close_inventory",
        )

        for (tag in buttonTags) {
            composeRule.onNodeWithTag(tag).performMouseInput {
                moveTo(center)
                press(MouseButton.Primary)
                moveBy(Offset(40f * density, 28f * density))
                moveBy(Offset(40f * density, 28f * density))
                release(MouseButton.Primary)
            }
            composeRule.waitForIdle()
            assertEquals(
                "Primary mouse drag off $tag must not move floater",
                startRect,
                host.layoutState.value.panels["inventory"]!!.floatRectDp,
            )
            assertTrue(
                "Primary mouse drag off $tag must not close or minimise floater",
                host.layoutState.value.panels["inventory"]!!.open,
            )
            val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()

            composeRule.onNodeWithTag(tag).performTouchInput {
                down(center)
                moveBy(Offset(40f * density, 28f * density))
                moveBy(Offset(40f * density, 28f * density))
                up()
            }
            composeRule.waitForIdle()
            assertEquals(
                "Touch drag off $tag must not move floater",
                startRect,
                host.layoutState.value.panels["inventory"]!!.floatRectDp,
            )
            assertTrue(
                "Touch drag off $tag must not close or minimise floater",
                host.layoutState.value.panels["inventory"]!!.open,
            )
            val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()
        }

        // Open additional inventory windows up to the cap so titleBarExtraAction becomes disabled.
        repeat(LpLayoutModel.MAX_INVENTORY_FLOATERS) {
            val _ = host.openNewInventoryWindow()
        }
        host.focusLayoutPanel("inventory")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floater_inventory_new_window").performMouseInput {
            moveTo(center)
            press(MouseButton.Primary)
            moveBy(Offset(40f * density, 28f * density))
            moveBy(Offset(40f * density, 28f * density))
            release(MouseButton.Primary)
        }
        composeRule.waitForIdle()
        assertEquals(
            "Primary mouse drag off disabled titleBarExtraAction must not move floater",
            startRect,
            host.layoutState.value.panels["inventory"]!!.floatRectDp,
        )

        composeRule.onNodeWithTag("floater_inventory_new_window").performTouchInput {
            down(center)
            moveBy(Offset(40f * density, 28f * density))
            moveBy(Offset(40f * density, 28f * density))
            up()
        }
        composeRule.waitForIdle()
        assertEquals(
            "Touch drag off disabled titleBarExtraAction must not move floater",
            startRect,
            host.layoutState.value.panels["inventory"]!!.floatRectDp,
        )

        // Pressing and releasing inside a caption button still invokes onClick normally.
        composeRule.onNodeWithTag("floater_shade_inventory").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_inventory").assertDoesNotExist()

        composeRule.onNodeWithTag("floater_shade_inventory").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()
    }

    @Test
    fun macAquaTrafficLightPressAndDragCancellationDoesNotMoveFloater() {
        val startRect = LpRect(xDp = 240, yDp = 200, widthDp = 360, heightDp = 240)
        var currentRect by mutableStateOf(startRect)
        var rectChangeCount = 0
        var closeCount = 0
        var minimiseCount = 0
        var shadeCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("mac_aqua"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "aqua_cancel",
                        title = "Aqua Window",
                        rect = currentRect,
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { updated ->
                            currentRect = updated
                            rectChangeCount += 1
                        },
                        onToggleShade = { shadeCount += 1 },
                        onMinimise = { minimiseCount += 1 },
                        onClose = { closeCount += 1 },
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        val trafficLightTags = listOf(
            "floater_close_aqua_cancel",
            "floater_minimise_aqua_cancel",
            "floater_shade_aqua_cancel",
        )

        for (tag in trafficLightTags) {
            composeRule.onNodeWithTag(tag).performMouseInput {
                moveTo(center)
                press(MouseButton.Primary)
                moveBy(Offset(40f * density, 28f * density))
                moveBy(Offset(40f * density, 28f * density))
                release(MouseButton.Primary)
            }
            composeRule.waitForIdle()
            assertEquals("Primary mouse drag off $tag must not move floater", 0, rectChangeCount)
            assertEquals("Primary mouse drag off $tag must not close floater", 0, closeCount)
            assertEquals("Primary mouse drag off $tag must not minimise floater", 0, minimiseCount)
            assertEquals("Primary mouse drag off $tag must not toggle shade", 0, shadeCount)

            composeRule.onNodeWithTag(tag).performTouchInput {
                down(center)
                moveBy(Offset(40f * density, 28f * density))
                moveBy(Offset(40f * density, 28f * density))
                up()
            }
            composeRule.waitForIdle()
            assertEquals("Touch drag off $tag must not move floater", 0, rectChangeCount)
            assertEquals("Touch drag off $tag must not close floater", 0, closeCount)
            assertEquals("Touch drag off $tag must not minimise floater", 0, minimiseCount)
            assertEquals("Touch drag off $tag must not toggle shade", 0, shadeCount)
        }

        // Normal click on a traffic light still invokes its action.
        composeRule.onNodeWithTag("floater_shade_aqua_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals("Normal click on Aqua shade traffic light must invoke onToggleShade", 1, shadeCount)
        assertEquals("Normal click on Aqua shade traffic light must not move floater", 0, rectChangeCount)

        // Dragging the title strip still moves the floater.
        composeRule.onNodeWithTag("floater_title_aqua_cancel").performMouseInput {
            moveTo(center)
            press(MouseButton.Primary)
            moveBy(Offset(24f * density, 16f * density))
            moveBy(Offset(40f * density, 24f * density))
            release(MouseButton.Primary)
        }
        composeRule.waitForIdle()
        assertTrue("Primary mouse drag on Aqua title strip must move floater", rectChangeCount > 0)
        assertTrue("Aqua title strip drag must move xDp", currentRect.xDp > startRect.xDp)
        assertTrue("Aqua title strip drag must move yDp", currentRect.yDp > startRect.yDp)
    }

    @Test
    fun unfocusedFloaterSecondaryAndTertiaryClicksDoNotFocusOrLeakToViewport() {
        var focusCount = 0
        var leakedDownCount = 0
        val startRect = LpRect(xDp = 240, yDp = 200, widthDp = 360, heightDp = 240)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (!down.isConsumed) {
                                        leakedDownCount += 1
                                    }
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.changes.none { it.pressed }) break
                                    }
                                }
                            },
                    )
                    FloaterWindowFrame(
                        panelId = "bg_guard",
                        title = "Background Window",
                        rect = startRect,
                        viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP),
                        stackIndex = 1,
                        isFocused = false,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = { focusCount += 1 },
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (tag in listOf("floater_body_bg_guard", "floater_title_bg_guard")) {
            for (button in listOf(MouseButton.Secondary, MouseButton.Tertiary)) {
                composeRule.onNodeWithTag(tag).performMouseInput {
                    click(center, button)
                }
                composeRule.waitForIdle()
                assertEquals("$button click on unfocused $tag must not invoke onFocus", 0, focusCount)
                assertEquals("$button click on unfocused $tag must not leak to viewport", 0, leakedDownCount)
            }
        }

        // Primary mouse click on unfocused body focuses the floater without leaking.
        composeRule.onNodeWithTag("floater_body_bg_guard").performMouseInput {
            click(center, MouseButton.Primary)
        }
        composeRule.waitForIdle()
        assertTrue("Primary mouse click on unfocused body must invoke onFocus", focusCount >= 1)
        assertEquals("Primary mouse click on unfocused body must not leak to viewport", 0, leakedDownCount)

        // Touch press on title also focuses the floater without leaking.
        val focusCountAfterPrimary = focusCount
        composeRule.onNodeWithTag("floater_title_bg_guard").performTouchInput {
            down(center)
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Touch press on title must invoke onFocus", focusCount > focusCountAfterPrimary)
        assertEquals("Touch press on title must not leak to viewport", 0, leakedDownCount)
    }

    @Test
    fun unfocusedFloaterSecondaryAndTertiaryClicksPreserveStackOrder() {
        closeAllCanonicalFloaters()
        host.floatLayoutPanel("inventory", LpRect(xDp = 120, yDp = 160, widthDp = 360, heightDp = 240))
        host.floatLayoutPanel("friends", LpRect(xDp = 560, yDp = 160, widthDp = 360, heightDp = 240))
        host.focusLayoutPanel("friends")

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

        val initialInventoryStack = host.layoutState.value.panels["inventory"]!!.stackIndex
        val initialFriendsStack = host.layoutState.value.panels["friends"]!!.stackIndex
        assertTrue(
            "friends must start focused above inventory",
            initialFriendsStack > initialInventoryStack,
        )

        for (tag in listOf("floater_body_inventory", "floater_title_inventory")) {
            for (button in listOf(MouseButton.Secondary, MouseButton.Tertiary)) {
                composeRule.onNodeWithTag(tag).performMouseInput {
                    click(center, button)
                }
                composeRule.waitForIdle()
                assertEquals(
                    "$button click on unfocused $tag must not change inventory stackIndex",
                    initialInventoryStack,
                    host.layoutState.value.panels["inventory"]!!.stackIndex,
                )
                assertEquals(
                    "$button click on unfocused $tag must not change friends stackIndex",
                    initialFriendsStack,
                    host.layoutState.value.panels["friends"]!!.stackIndex,
                )
            }
        }

        // Primary mouse click on the unfocused inventory body raises it above friends.
        composeRule.onNodeWithTag("floater_body_inventory").performMouseInput {
            click(center, MouseButton.Primary)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Primary click on unfocused inventory body must raise inventory above friends",
            host.layoutState.value.panels["inventory"]!!.stackIndex >
                host.layoutState.value.panels["friends"]!!.stackIndex,
        )
    }

    private fun captureNodeBitmap(
        rootView: View,
        tag: String,
        useUnmergedTree: Boolean = false,
    ): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree)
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

    private fun Bitmap.edgeLuminance(topEdge: Boolean): Double {
        val y = if (topEdge) 0 else height - 1
        val x = width / 2
        val pixel = getPixel(x, y)
        return 0.2126 * AndroidColor.red(pixel) +
            0.7152 * AndroidColor.green(pixel) +
            0.0722 * AndroidColor.blue(pixel)
    }

    private fun pointerHoverIconsForTag(tag: String): List<PointerIcon> = composeRule.onNodeWithTag(tag)
        .fetchSemanticsNode()
        .layoutInfo
        .getModifierInfo()
        .mapNotNull { info ->
            val mod = info.modifier
            if (mod.javaClass.simpleName != "PointerHoverIconModifierElement") return@mapNotNull null
            val iconField = mod.javaClass.declaredFields.firstOrNull { it.name == "icon" } ?: return@mapNotNull null
            iconField.isAccessible = true
            iconField.get(mod) as? PointerIcon
        }

    private fun closeAllCanonicalFloaters() {
        for (panelId in CANONICAL_FLOATER_IDS) {
            host.closeLayoutPanel(panelId)
        }
        host.closeAllInventoryWindows()
    }

    @Composable
    private fun StatefulTestFloaterBody(
        panelId: String,
        activeCompositions: MutableMap<String, Int>,
        latestListStates: MutableMap<String, LazyListState>,
    ) {
        DisposableEffect(panelId) {
            activeCompositions[panelId] = (activeCompositions[panelId] ?: 0) + 1
            onDispose {
                activeCompositions[panelId] = (activeCompositions[panelId] ?: 1) - 1
            }
        }
        var draft by rememberSaveable { mutableStateOf("") }
        val listState = rememberLazyListState()
        latestListStates[panelId] = listState
        Column(modifier = Modifier.fillMaxSize()) {
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("stateful_input_$panelId"),
            )
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("stateful_list_$panelId"),
            ) {
                items(40) { index ->
                    Text(
                        text = "$panelId item $index",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                    )
                }
            }
        }
    }

    @Test
    fun desktopMenuDockedToolsHoistAboveOverlappingFloatersAndConsumePointerEvents() {
        val snackbarHostState = SnackbarHostState()
        val camHudBridge = DesktopCameraHudOverlayBridge()
        val dockedToolBridge = DesktopDockedToolOverlayBridge()
        var hud2dEditMode by mutableStateOf(false)
        var floaterClicks = 0

        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
                if (host.layoutState.value.panels[panelDef.id]?.open == true) {
                    host.minimiseLayoutPanel(panelDef.id)
                }
            }
        }
        // Position an inventory floater directly over the top-right docked tool drawer region.
        host.floatLayoutPanel("inventory", LpRect(xDp = 980, yDp = 40, widthDp = 440, heightDp = 620))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.size(DESKTOP_WIDTH_DP.dp, DESKTOP_HEIGHT_DP.dp)) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { isDesktopFloatersActive, zenMode, onToggleZen, onOpenChatPanel ->
                            WorldScreen(
                                host = host,
                                zenMode = zenMode,
                                onToggleZen = onToggleZen,
                                onFocusChat = onOpenChatPanel,
                                isDesktopFloatersActive = isDesktopFloatersActive,
                                desktopCameraHudOverlayBridge = camHudBridge,
                                desktopDockedToolOverlayBridge = dockedToolBridge,
                                onHud2dEditLayoutModeChanged = { hud2dEditMode = it },
                            )
                        },
                        desktopCameraHudOverlay = { HoistedDesktopCameraHudOverlay(bridge = camHudBridge) },
                        desktopDockedToolOverlay = { HoistedDesktopDockedToolOverlay(bridge = dockedToolBridge) },
                        hasHoistedDockedTool = dockedToolBridge.visible,
                        hud2dEditLayoutMode = hud2dEditMode,
                        panelContentOverride = { panelId ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(panelId) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = true)
                                            floaterClicks++
                                        }
                                    }
                                    .testTag("overlapping_floater_content_$panelId"),
                            )
                        },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Docked tool bridge should start inactive", dockedToolBridge.visible)
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()

        // Open a docked World tool (Area Search) via ViewerHost desktop menu path.
        composeRule.runOnIdle { host.pendingWorldToolNavigation.value = System.nanoTime() to "AREA_SEARCH" }
        composeRule.waitForIdle()

        assertTrue("Docked tool bridge should be hoisted in Desktop Floaters mode", dockedToolBridge.visible)
        composeRule.onNodeWithTag("desktop_docked_tool_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").assertIsDisplayed()
        composeRule.onNodeWithTag("area_search_panel").assertIsDisplayed()

        // Tap inside the hoisted docked tool frame where the inventory floater overlaps underneath;
        // the hoisted docked tool must consume pointer events without leaking clicks to the floater.
        val floaterClicksBefore = floaterClicks
        composeRule.onNodeWithTag("world_docked_trailing_drawer_slot").performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(
            "Pointer events inside the hoisted docked tool must not leak to overlapping floaters",
            floaterClicksBefore,
            floaterClicks,
        )

        // Switching to Zen mode hides both floaters and hoisted Layer 3 overlays.
        composeRule.runOnIdle { host.zenModeActive.value = !host.zenModeActive.value }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_docked_tool_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertDoesNotExist()
    }

    @Test
    fun hud2dEditLayoutRequestSuspendsFloatersShowsSnapGridAndUnHoistedCameraHudAndRestoresOnExit() {
        val snackbarHostState = SnackbarHostState()
        val camHudBridge = DesktopCameraHudOverlayBridge()
        val dockedToolBridge = DesktopDockedToolOverlayBridge()
        var hud2dEditMode by mutableStateOf(false)

        host.setDesktopCameraHudVisible(true)
        for (panelDef in LpLayoutModel.REGISTRY) {
            if (panelDef.id != "world_3d") {
                host.closeLayoutPanel(panelDef.id)
                if (host.layoutState.value.panels[panelDef.id]?.open == true) {
                    host.minimiseLayoutPanel(panelDef.id)
                }
            }
        }
        host.floatLayoutPanel("settings", LpRect(xDp = 120, yDp = 80, widthDp = 520, heightDp = 520))
        host.floatLayoutPanel("inventory", LpRect(xDp = 760, yDp = 100, widthDp = 420, heightDp = 440))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                Box(modifier = Modifier.size(DESKTOP_WIDTH_DP.dp, DESKTOP_HEIGHT_DP.dp)) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { isDesktopFloatersActive, zenMode, onToggleZen, onOpenChatPanel ->
                            WorldScreen(
                                host = host,
                                zenMode = zenMode,
                                onToggleZen = onToggleZen,
                                onFocusChat = onOpenChatPanel,
                                isDesktopFloatersActive = isDesktopFloatersActive,
                                desktopCameraHudOverlayBridge = camHudBridge,
                                desktopDockedToolOverlayBridge = dockedToolBridge,
                                onHud2dEditLayoutModeChanged = { hud2dEditMode = it },
                            )
                        },
                        desktopCameraHudOverlay = { HoistedDesktopCameraHudOverlay(bridge = camHudBridge) },
                        desktopDockedToolOverlay = { HoistedDesktopDockedToolOverlay(bridge = dockedToolBridge) },
                        hasHoistedDockedTool = dockedToolBridge.visible,
                        hud2dEditLayoutMode = hud2dEditMode,
                        panelContentOverride = { panelId ->
                            Text(text = panelId, modifier = Modifier.testTag("fake_panel_content_$panelId"))
                        },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val panelsBeforeEdit = host.layoutState.value.panels
        composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        assertTrue("DesktopCameraHud should be hoisted before 2D HUD edit mode", camHudBridge.visible)

        // Trigger 2D HUD edit mode (same path as SettingsHudOverlayLayoutPanel).
        composeRule.runOnIdle { host.requestHud2dEditLayoutMode() }
        composeRule.waitForIdle()

        assertTrue("hud2dEditLayoutMode should be active", hud2dEditMode)
        composeRule.onNodeWithTag("desktop_floaters_safe_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertDoesNotExist()
        assertFalse("DesktopCameraHud must un-hoist during 2D HUD edit mode", camHudBridge.visible)
        composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_2d_edit_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        assertEquals(
            "Entering 2D HUD edit mode must not mutate LpLayoutState.panels",
            panelsBeforeEdit,
            host.layoutState.value.panels,
        )

        // Exit 2D HUD edit mode via Done button; all floaters restore in place and Camera HUD re-hoists.
        composeRule.onNodeWithTag("world_hud_2d_edit_done").performClick()
        composeRule.waitForIdle()

        assertFalse("hud2dEditLayoutMode should be cleared after Done", hud2dEditMode)
        composeRule.onNodeWithTag("desktop_floaters_safe_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        assertTrue("DesktopCameraHud should re-hoist after exiting 2D HUD edit mode", camHudBridge.visible)
        assertEquals(
            "Exiting 2D HUD edit mode must preserve exact LpLayoutState.panels geometry and stack order",
            panelsBeforeEdit,
            host.layoutState.value.panels,
        )
    }

    @Test
    fun defaultOpenChatFriendsAndRadarShadeAndUnshadeOnFirstClickAndTitlebarDoubleTap() {
        // Fresh default state: chat (BOTTOM), friends (LEFT), radar (RIGHT) are open in docked slots
        // without any prior drag, resize, or floatLayoutPanel call.
        assertEquals(LpDockSlot.BOTTOM, host.layoutState.value.panels["chat"]?.slot)
        assertEquals(LpDockSlot.LEFT, host.layoutState.value.panels["friends"]?.slot)
        assertEquals(LpDockSlot.RIGHT, host.layoutState.value.panels["radar"]?.slot)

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

        // First-attempt Shade button click collapses and expands each default-open floater while keeping floatRectDp == null.
        for (panelId in listOf("chat", "friends", "radar")) {
            val _ = composeRule.onNodeWithTag("floater_body_$panelId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_shade_$panelId").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("floater_body_$panelId").assertDoesNotExist()
            val shadedPanel = requireNotNull(host.layoutState.value.panels[panelId])
            assertEquals("$panelId should promote to FLOATING on shade", LpDockSlot.FLOATING, shadedPanel.slot)
            assertTrue("$panelId should be marked shaded", shadedPanel.shaded)
            assertNull("$panelId must keep floatRectDp == null when shaded unmoved", shadedPanel.floatRectDp)

            val _ = composeRule.onNodeWithTag("floater_shade_$panelId").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("floater_body_$panelId").assertIsDisplayed()
            val unshadedPanel = requireNotNull(host.layoutState.value.panels[panelId])
            assertFalse("$panelId should be unshaded", unshadedPanel.shaded)
            assertNull("$panelId must keep floatRectDp == null after unshading", unshadedPanel.floatRectDp)
        }

        // Reset back to docked slots and verify first-attempt titlebar double-tap collapses and expands each panel.
        composeRule.runOnIdle {
            val _ = host.layoutPackController.dockPanel("chat", LpDockSlot.BOTTOM)
            val _ = host.layoutPackController.dockPanel("friends", LpDockSlot.LEFT)
            val _ = host.layoutPackController.dockPanel("radar", LpDockSlot.RIGHT)
        }
        composeRule.waitForIdle()

        for (panelId in listOf("chat", "friends", "radar")) {
            val _ = composeRule.onNodeWithTag("floater_body_$panelId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_titlebar_$panelId").performTouchInput {
                doubleClick(position = Offset(24f, centerY))
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("floater_body_$panelId").assertDoesNotExist()
            assertEquals(LpDockSlot.FLOATING, host.layoutState.value.panels[panelId]?.slot)
            assertNull(host.layoutState.value.panels[panelId]?.floatRectDp)

            val _ = composeRule.onNodeWithTag("floater_titlebar_$panelId").performTouchInput {
                doubleClick(position = Offset(24f, centerY))
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("floater_body_$panelId").assertIsDisplayed()
            assertFalse(host.layoutState.value.panels[panelId]?.shaded == true)
            assertNull(host.layoutState.value.panels[panelId]?.floatRectDp)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun rtlDesktopFloaterTitlebarDragAndPerimeterResizesTrackPhysicalPointerDirections() {
        for (panelId in CANONICAL_FLOATER_IDS) {
            host.closeLayoutPanel(panelId)
        }
        val initialRect = LpRect(xDp = 240, yDp = 120, widthDp = 360, heightDp = 280)
        host.floatLayoutPanel("chat", initialRect)

        var hostView: View? = null
        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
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
        }
        composeRule.waitForIdle()

        val initialBounds = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
        assertEquals(
            "RTL floater must anchor to physical top-left xDp instead of mirroring from right edge",
            initialRect.xDp.toFloat(),
            initialBounds.left.value,
            2f,
        )

        // Titlebar drag right moves the floater physically right (increasing xDp).
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX + 80f, centerY),
                durationMillis = 120,
            )
        }
        composeRule.waitForIdle()

        val afterDragRightRect = requireNotNull(host.layoutState.value.panels["chat"]?.floatRectDp)
        val afterDragRightBounds = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
        assertTrue(
            "RTL titlebar drag right must increase xDp (was ${initialRect.xDp}, now ${afterDragRightRect.xDp})",
            afterDragRightRect.xDp > initialRect.xDp + 20,
        )
        assertTrue(
            "RTL titlebar drag right must move rendered left bound right (was ${initialBounds.left}, now ${afterDragRightBounds.left})",
            afterDragRightBounds.left > initialBounds.left + 20.dp,
        )

        // Titlebar drag left moves the floater physically left (decreasing xDp).
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX - 60f, centerY),
                durationMillis = 120,
            )
        }
        composeRule.waitForIdle()

        val afterDragLeftRect = requireNotNull(host.layoutState.value.panels["chat"]?.floatRectDp)
        val afterDragLeftBounds = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
        assertTrue(
            "RTL titlebar drag left must decrease xDp (was ${afterDragRightRect.xDp}, now ${afterDragLeftRect.xDp})",
            afterDragLeftRect.xDp < afterDragRightRect.xDp - 15,
        )
        assertTrue(
            "RTL titlebar drag left must move rendered left bound left (was ${afterDragRightBounds.left}, now ${afterDragLeftBounds.left})",
            afterDragLeftBounds.left < afterDragRightBounds.left - 15.dp,
        )

        // Verify left/right edge and corner handles stay pinned to physical edges in RTL.
        val floaterBounds = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
        val leftEdgeBounds = composeRule.onNodeWithTag("floater_resize_left_chat").getUnclippedBoundsInRoot()
        val rightEdgeBounds = composeRule.onNodeWithTag("floater_resize_right_chat").getUnclippedBoundsInRoot()
        val topLeftBounds = composeRule.onNodeWithTag("floater_resize_top_left_chat").getUnclippedBoundsInRoot()
        val topRightBounds = composeRule.onNodeWithTag("floater_resize_top_right_chat").getUnclippedBoundsInRoot()
        val bottomLeftBounds = composeRule.onNodeWithTag("floater_resize_bottom_left_chat").getUnclippedBoundsInRoot()
        val bottomRightBounds = composeRule.onNodeWithTag("floater_resize_chat").getUnclippedBoundsInRoot()
        val primaryGripBounds = composeRule.onNodeWithTag("floater_resize_grip_chat").getUnclippedBoundsInRoot()

        assertTrue(
            "LEFT resize handle ($leftEdgeBounds) must sit on physical left of floater ($floaterBounds)",
            leftEdgeBounds.left < floaterBounds.left + floaterBounds.width / 4,
        )
        assertTrue(
            "RIGHT resize handle ($rightEdgeBounds) must sit on physical right of floater ($floaterBounds)",
            rightEdgeBounds.right > floaterBounds.right - floaterBounds.width / 4,
        )
        assertTrue(
            "TOP_LEFT handle ($topLeftBounds) must be left of TOP_RIGHT ($topRightBounds)",
            topLeftBounds.left < topRightBounds.left,
        )
        assertTrue(
            "BOTTOM_LEFT handle ($bottomLeftBounds) must be left of BOTTOM_RIGHT ($bottomRightBounds)",
            bottomLeftBounds.left < bottomRightBounds.left,
        )
        assertTrue(
            "Primary grip icon ($primaryGripBounds) must align inside physical bottom-left (logical bottom-end) handle ($bottomLeftBounds)",
            primaryGripBounds.left >= bottomLeftBounds.left - 0.5.dp &&
                primaryGripBounds.right <= bottomLeftBounds.right + 0.5.dp,
        )

        // Verify primary resize handle role (TalkBack semantics, D-pad capture, and gesture exclusion)
        // moves to physical bottom-left in RTL while bottom-right remains a secondary corner handle.
        val bottomLeftNode = composeRule.onNodeWithTag("floater_resize_bottom_left_chat")
        val bottomRightNode = composeRule.onNodeWithTag("floater_resize_chat")
        val bottomLeftConfig = bottomLeftNode.fetchSemanticsNode().config
        val bottomRightConfig = bottomRightNode.fetchSemanticsNode().config
        assertTrue(
            "RTL bottom-left primary handle must expose contentDescription",
            bottomLeftConfig.getOrNull(SemanticsProperties.ContentDescription).orEmpty().isNotEmpty(),
        )
        assertTrue(
            "RTL bottom-left primary handle must expose customActions",
            bottomLeftConfig.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty(),
        )
        assertTrue(
            "RTL bottom-left primary handle must be focusable for D-pad capture",
            SemanticsActions.RequestFocus in bottomLeftConfig,
        )
        assertNull(
            "RTL bottom-right secondary handle must not expose primary contentDescription",
            bottomRightConfig.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertTrue(
            "RTL bottom-right secondary handle must not expose primary customActions",
            bottomRightConfig.getOrNull(SemanticsActions.CustomActions).isNullOrEmpty(),
        )
        assertFalse(
            "RTL bottom-right secondary handle must not attach D-pad capture focusability",
            SemanticsActions.RequestFocus in bottomRightConfig,
        )

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val exclusionRects = view.systemGestureExclusionRects
        assertEquals(
            "Expected exactly one systemGestureExclusion rect for the RTL primary resize handle",
            1,
            exclusionRects.size,
        )
        val exclusionRect = exclusionRects.single()
        assertTrue(
            "RTL exclusion left (${exclusionRect.left}) should match bottom-left handle left (${bottomLeftBounds.left.value * density})",
            abs(exclusionRect.left - bottomLeftBounds.left.value * density) <= 2f,
        )
        assertTrue(
            "RTL exclusion top (${exclusionRect.top}) should match bottom-left handle top (${bottomLeftBounds.top.value * density})",
            abs(exclusionRect.top - bottomLeftBounds.top.value * density) <= 2f,
        )
        assertTrue(
            "RTL exclusion width (${exclusionRect.width()}) should match bottom-left handle width (${bottomLeftBounds.width.value * density})",
            abs(exclusionRect.width() - bottomLeftBounds.width.value * density) <= 2f,
        )
        assertTrue(
            "RTL exclusion height (${exclusionRect.height()}) should match bottom-left handle height (${bottomLeftBounds.height.value * density})",
            abs(exclusionRect.height() - bottomLeftBounds.height.value * density) <= 2f,
        )
        assertTrue(
            "RTL exclusion height (${exclusionRect.height() / density}dp) must stay well under Android's 200dp edge cap",
            exclusionRect.height() / density <= 200f,
        )

        // Verify D-pad capture resize works on the RTL bottom-left primary handle.
        val beforeDpadResize = requireNotNull(host.layoutState.value.panels["chat"]?.floatRectDp)
        val _ = bottomLeftNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = bottomLeftNode.performKeyInput {
            pressKey(Key.DirectionCenter)
        }
        composeRule.waitForIdle()
        val _ = bottomLeftNode.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionDown)
        }
        composeRule.waitForIdle()
        val afterDpadResize = requireNotNull(host.layoutState.value.panels["chat"]?.floatRectDp)
        assertTrue(
            "RTL D-pad capture on bottom-left handle must widen floater (was ${beforeDpadResize.widthDp}, now ${afterDpadResize.widthDp})",
            afterDpadResize.widthDp > beforeDpadResize.widthDp,
        )
        assertTrue(
            "RTL D-pad capture on bottom-left handle must heighten floater (was ${beforeDpadResize.heightDp}, now ${afterDpadResize.heightDp})",
            afterDpadResize.heightDp > beforeDpadResize.heightDp,
        )
        val _ = bottomLeftNode.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        // Verify corner cursor directions match physical corners in RTL.
        val expectedCornerIcons = mapOf(
            "floater_resize_top_left_chat" to AndroidPointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW,
            "floater_resize_top_right_chat" to AndroidPointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW,
            "floater_resize_bottom_left_chat" to AndroidPointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW,
            "floater_resize_chat" to AndroidPointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW,
        )
        for ((tag, iconType) in expectedCornerIcons) {
            assertEquals(
                "$tag must attach physical diagonal PointerIcon($iconType) in RTL",
                listOf(PointerIcon(iconType)),
                pointerHoverIconsForTag(tag),
            )
        }

        // Right-edge resize dragging physically right expands width while anchoring xDp.
        val beforeRightResize = requireNotNull(host.layoutState.value.panels["chat"]?.floatRectDp)
        val _ = composeRule.onNodeWithTag("floater_resize_right_chat").performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX + 70f, centerY),
                durationMillis = 120,
            )
        }
        composeRule.waitForIdle()

        val afterRightResize = requireNotNull(host.layoutState.value.panels["chat"]?.floatRectDp)
        assertEquals("RTL right-edge resize must keep xDp anchored", beforeRightResize.xDp, afterRightResize.xDp)
        assertTrue(
            "RTL right-edge drag right must widen floater (was ${beforeRightResize.widthDp}, now ${afterRightResize.widthDp})",
            afterRightResize.widthDp > beforeRightResize.widthDp + 20,
        )

        // Left-edge resize dragging physically right shrinks width and moves xDp right while anchoring right edge.
        val beforeLeftResize = afterRightResize
        val anchoredRightEdge = beforeLeftResize.xDp + beforeLeftResize.widthDp
        val _ = composeRule.onNodeWithTag("floater_resize_left_chat").performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX + 60f, centerY),
                durationMillis = 120,
            )
        }
        composeRule.waitForIdle()

        val afterLeftResize = requireNotNull(host.layoutState.value.panels["chat"]?.floatRectDp)
        assertTrue(
            "RTL left-edge drag right must move xDp right (was ${beforeLeftResize.xDp}, now ${afterLeftResize.xDp})",
            afterLeftResize.xDp > beforeLeftResize.xDp + 15,
        )
        assertTrue(
            "RTL left-edge drag right must narrow floater (was ${beforeLeftResize.widthDp}, now ${afterLeftResize.widthDp})",
            afterLeftResize.widthDp < beforeLeftResize.widthDp - 15,
        )
        assertEquals(
            "RTL left-edge resize must keep physical right edge anchored",
            anchoredRightEdge,
            afterLeftResize.xDp + afterLeftResize.widthDp,
        )
    }

    @Test
    fun orbitalHudFloaterResizeGripStaysInsideRoundedCornerArcWhileOuterCornerStillResizes() {
        assertEquals(0.dp, floaterResizeGripCornerInset(10.dp))
        assertEquals(FLOATER_RESIZE_CORNER_SIZE, floaterPrimaryResizeCornerSize(10.dp))

        val expectedInset = floaterResizeGripCornerInset(26.dp)
        val expectedCornerSize = floaterPrimaryResizeCornerSize(26.dp)
        assertEquals(7.615f, expectedInset.value, 0.05f)
        assertEquals(23.615f, expectedCornerSize.value, 0.05f)

        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val initialRect = LpRect(xDp = 200, yDp = 160, widthDp = 360, heightDp = 280)
        var currentRect by mutableStateOf(initialRect)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.ORBITAL,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "orbital_grip",
                        title = "Orbital",
                        rect = currentRect,
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { currentRect = it },
                        onTransientRectChange = { currentRect = it },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bottomBounds = composeRule.onNodeWithTag("floater_resize_bottom_orbital_grip").getUnclippedBoundsInRoot()
        val rightBounds = composeRule.onNodeWithTag("floater_resize_right_orbital_grip").getUnclippedBoundsInRoot()
        val bottomRightBounds = composeRule.onNodeWithTag("floater_resize_orbital_grip").getUnclippedBoundsInRoot()
        val gripBounds = composeRule.onNodeWithTag("floater_resize_grip_orbital_grip").getUnclippedBoundsInRoot()

        // Primary corner handle expands to accommodate the radius-aware inset without shrinking below 16dp.
        assertEquals(expectedCornerSize.value, bottomRightBounds.width.value, 1f)
        assertEquals(expectedCornerSize.value, bottomRightBounds.height.value, 1f)
        assertEquals(564f, bottomRightBounds.right.value, 1f)
        assertEquals(444f, bottomRightBounds.bottom.value, 1f)

        // Adjacent BOTTOM and RIGHT edge handles do not overlap the expanded bottom-right corner handle.
        assertTrue(
            "BOTTOM handle right (${bottomBounds.right}) must not overlap primary corner left (${bottomRightBounds.left})",
            bottomBounds.right <= bottomRightBounds.left + 0.5.dp,
        )
        assertTrue(
            "RIGHT handle bottom (${rightBounds.bottom}) must not overlap primary corner top (${bottomRightBounds.top})",
            rightBounds.bottom <= bottomRightBounds.top + 0.5.dp,
        )

        // Grip icon (12dp x 12dp) must sit inside the 26dp bottom-right quarter-circle arc of frame (560, 440).
        val arcRadiusDp = 26f
        val arcCenterX = 560f - arcRadiusDp
        val arcCenterY = 440f - arcRadiusDp
        val dx = (gripBounds.right.value - arcCenterX).coerceAtLeast(0f)
        val dy = (gripBounds.bottom.value - arcCenterY).coerceAtLeast(0f)
        val distanceFromArcCenter = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        assertTrue(
            "Orbital HUD resize grip bottom-right (${gripBounds.right}, ${gripBounds.bottom}) must stay inside 26dp corner arc (dist=$distanceFromArcCenter)",
            distanceFromArcCenter <= arcRadiusDp + 0.5f,
        )
        assertTrue(
            "Orbital HUD resize grip must be inset from frame bottom-right (560, 440), was (${gripBounds.right}, ${gripBounds.bottom})",
            gripBounds.right.value <= 560f - expectedInset.value + 0.5f &&
                gripBounds.bottom.value <= 440f - expectedInset.value + 0.5f,
        )

        // Dragging from the outer 4dp corner (562dp, 442dp — 2dp outside the inner frame) must still resize.
        val density = composeRule.density.density
        val _ = composeRule.onRoot().performTouchInput {
            down(Offset(562f * density, 442f * density))
            moveBy(Offset(24f * density, 24f * density))
            moveBy(Offset(32f * density, 32f * density))
            up()
        }
        composeRule.waitForIdle()
        assertTrue(
            "Orbital HUD outer 4dp corner drag must still resize width (was ${initialRect.widthDp}, now ${currentRect.widthDp})",
            currentRect.widthDp > initialRect.widthDp,
        )
        assertTrue(
            "Orbital HUD outer 4dp corner drag must still resize height (was ${initialRect.heightDp}, now ${currentRect.heightDp})",
            currentRect.heightDp > initialRect.heightDp,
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
