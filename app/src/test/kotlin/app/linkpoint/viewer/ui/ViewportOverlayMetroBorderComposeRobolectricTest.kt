package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.mapCartographicPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Robolectric Compose regression tests verifying that floating viewport overlays
 * ([RootZenExitChromePreview] and [WorldMapTileBadges]) render contrast-clamped
 * `viewportOverlayBorder` strokes under the Metro (`CardStyle.FLAT`) layout pack in
 * both standard (1.dp) and high-contrast (2.dp) modes.
 */
@RunWith(RobolectricTestRunner::class)
class ViewportOverlayMetroBorderComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeBorders(root: LayoutInfo): List<ObservedBorder> {
        val borders = mutableListOf<ObservedBorder>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            borders.addAll(current.observedBorders())
            val getChildren = current.javaClass.methods.firstOrNull {
                (it.name == "getChildren" || it.name.startsWith("getChildren$")) && it.parameterCount == 0
            }
            val children = (getChildren?.invoke(current) as? List<*>)?.filterIsInstance<LayoutInfo>().orEmpty()
            queue.addAll(children)
        }
        return borders
    }

    private fun findNearestAncestorBorders(start: LayoutInfo): List<ObservedBorder> {
        var current: LayoutInfo? = start
        while (current != null) {
            val borders = current.observedBorders()
            if (borders.isNotEmpty()) return borders
            current = current.parentInfo
        }
        return emptyList()
    }

    @Test
    fun rootZenExitChromePreviewRendersMetroViewportOverlayBordersInStandardAndHighContrastModes() {
        var highContrast by mutableStateOf(false)
        var observedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast,
            ) {
                observedLook = LocalLinkpointLook.current
                RootZenExitChromePreview(
                    formattedTitle = "Ahern",
                    destination = NavDestination.WORLD,
                    alpha = 1f,
                )
            }
        }

        composeRule.waitForIdle()
        val stdLook = requireNotNull(observedLook)
        val stdExpectedBorder = requireNotNull(stdLook.viewportOverlayBorder)
        assertEquals(1.dp, stdExpectedBorder.width)
        val stdRoot = composeRule.onNodeWithTag("zen_exit_chrome_preview").fetchSemanticsNode().layoutInfo
        val stdBorders = collectSubtreeBorders(stdRoot)
        assertTrue(
            "Metro RootZenExitChromePreview must draw viewportOverlayBorder on both top and bottom bars; found ${stdBorders.size}",
            stdBorders.size >= 2,
        )
        stdBorders.forEach { border ->
            assertEquals(stdExpectedBorder.width, border.width)
            assertNotNull(border.color)
        }

        highContrast = true
        composeRule.waitForIdle()
        val hcLook = requireNotNull(observedLook)
        val hcExpectedBorder = requireNotNull(hcLook.viewportOverlayBorder)
        assertEquals(2.dp, hcExpectedBorder.width)
        val hcRoot = composeRule.onNodeWithTag("zen_exit_chrome_preview").fetchSemanticsNode().layoutInfo
        val hcBorders = collectSubtreeBorders(hcRoot)
        assertTrue(
            "High-contrast Metro RootZenExitChromePreview must draw viewportOverlayBorder on both bars; found ${hcBorders.size}",
            hcBorders.size >= 2,
        )
        hcBorders.forEach { border ->
            assertEquals(hcExpectedBorder.width, border.width)
            assertNotNull(border.color)
        }
    }

    @Test
    fun worldMapTileBadgesRenderMetroViewportOverlayBordersInStandardAndHighContrastModes() {
        var highContrast by mutableStateOf(false)
        var observedLook: ResolvedLook? = null
        val block = MapBlockInfo(
            x = 1000,
            y = 1000,
            name = "Ahern",
            access = 13,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 5,
            mapImageId = UUID(0L, 0L),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast,
            ) {
                observedLook = LocalLinkpointLook.current
                val mapPalette = LocalLinkpoint.current.mapCartographicPalette(highContrast = highContrast)
                Box(modifier = Modifier.size(160.dp)) {
                    WorldMapTileBadges(
                        gx = 1000,
                        gy = 1000,
                        tileRegionName = "Ahern",
                        isOnline = true,
                        resolvedAccess = 13,
                        block = block,
                        tileSizePx = 160f,
                        mapPalette = mapPalette,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stdLook = requireNotNull(observedLook)
        val stdExpectedBorder = requireNotNull(stdLook.viewportOverlayBorder)
        assertEquals(1.dp, stdExpectedBorder.width)

        val stdNameBadgeBorders = findNearestAncestorBorders(
            composeRule.onNodeWithText("Ahern", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Metro WorldMapTileBadges region-name badge must render viewportOverlayBorder", stdNameBadgeBorders.isNotEmpty())
        assertEquals(stdExpectedBorder.width, stdNameBadgeBorders.first().width)
        assertNotNull(stdNameBadgeBorders.first().color)

        val stdMetadataBadgeBorders = findNearestAncestorBorders(
            composeRule.onNodeWithTag("map_tile_metadata_1000_1000", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Metro WorldMapTileBadges metadata badge must render viewportOverlayBorder", stdMetadataBadgeBorders.isNotEmpty())
        assertEquals(stdExpectedBorder.width, stdMetadataBadgeBorders.first().width)
        assertNotNull(stdMetadataBadgeBorders.first().color)

        highContrast = true
        composeRule.waitForIdle()
        val hcLook = requireNotNull(observedLook)
        val hcExpectedBorder = requireNotNull(hcLook.viewportOverlayBorder)
        assertEquals(2.dp, hcExpectedBorder.width)

        val hcNameBadgeBorders = findNearestAncestorBorders(
            composeRule.onNodeWithText("Ahern", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue("High-contrast Metro region-name badge must render viewportOverlayBorder", hcNameBadgeBorders.isNotEmpty())
        assertEquals(hcExpectedBorder.width, hcNameBadgeBorders.first().width)
        assertNotNull(hcNameBadgeBorders.first().color)

        val hcMetadataBadgeBorders = findNearestAncestorBorders(
            composeRule.onNodeWithTag("map_tile_metadata_1000_1000", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue("High-contrast Metro metadata badge must render viewportOverlayBorder", hcMetadataBadgeBorders.isNotEmpty())
        assertEquals(hcExpectedBorder.width, hcMetadataBadgeBorders.first().width)
        assertNotNull(hcMetadataBadgeBorders.first().color)
    }
}
