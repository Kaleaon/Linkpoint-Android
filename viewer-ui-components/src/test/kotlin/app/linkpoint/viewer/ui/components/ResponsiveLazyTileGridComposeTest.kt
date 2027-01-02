package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResponsiveLazyTileGridComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun collapsesToSingleColumnAtLargeFontScaleAndCapsAtFourColumnsOnTablet() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val width = mutableStateOf(1280.dp)
        val fontScale = mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Column(modifier = Modifier.width(width.value).height(700.dp)) {
                        Text("Header", modifier = Modifier.testTag("parent_header"))
                        ResponsiveLazyTileGrid(
                            minColumnWidth = 136.dp,
                            maxColumns = 4,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            gridModifier = Modifier.testTag("test_responsive_lazy_grid"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            item(key = "banner", span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .testTag("grid_banner"),
                                ) {
                                    Text("Full-span banner")
                                }
                            }
                            items((1..20).toList(), key = { "tile_$it" }) { idx ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(80.dp)
                                        .testTag("grid_tile_$idx"),
                                ) {
                                    Text("Tile $idx")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1280dp tablet at 1.0x font scale caps at 4 columns (tiles 1..4 on row 1, tile 5 on row 2).
        val bannerBounds = composeRule.onNodeWithTag("grid_banner").getUnclippedBoundsInRoot()
        assertTrue("Expected full-span banner width > 1200dp, got ${bannerBounds.width}", bannerBounds.width > 1200.dp)

        val tile1 = composeRule.onNodeWithTag("grid_tile_1").getUnclippedBoundsInRoot()
        val tile4 = composeRule.onNodeWithTag("grid_tile_4").getUnclippedBoundsInRoot()
        val tile5 = composeRule.onNodeWithTag("grid_tile_5").getUnclippedBoundsInRoot()
        assertEquals("Tiles 1 and 4 should share the first row", tile1.top.value, tile4.top.value, 1f)
        assertTrue("Tile 5 should wrap to the second row when capped at 4 columns", tile5.top > tile1.top)

        // 360dp phone at 1.5x font scale collapses to 1 column.
        composeRule.runOnIdle {
            width.value = 360.dp
            fontScale.floatValue = 1.5f
        }
        composeRule.waitForIdle()

        val phoneTile1 = composeRule.onNodeWithTag("grid_tile_1").getUnclippedBoundsInRoot()
        val phoneTile2 = composeRule.onNodeWithTag("grid_tile_2").getUnclippedBoundsInRoot()
        assertTrue("Tile 2 must be below Tile 1 in 1-column large-font mode", phoneTile2.top >= phoneTile1.bottom)
        assertEquals("Tile 1 and Tile 2 should align on the same left edge", phoneTile1.left.value, phoneTile2.left.value, 1f)

        // 412dp phone at 2.0x font scale stays collapsed to 1 column.
        composeRule.runOnIdle {
            width.value = 412.dp
            fontScale.floatValue = 2.0f
        }
        composeRule.waitForIdle()

        val widePhoneTile1 = composeRule.onNodeWithTag("grid_tile_1").getUnclippedBoundsInRoot()
        val widePhoneTile2 = composeRule.onNodeWithTag("grid_tile_2").getUnclippedBoundsInRoot()
        assertTrue("Tile 2 must remain below Tile 1 at 412dp and 2.0x font scale", widePhoneTile2.top >= widePhoneTile1.bottom)

        // Verify gridModifier testTag sits on the scrollable LazyVerticalGrid node.
        val _ = composeRule
            .onNodeWithTag("test_responsive_lazy_grid")
            .performScrollToKey("tile_20")
        val _ = composeRule
            .onNodeWithTag("grid_tile_20")
            .assertIsDisplayed()
    }

    @Test
    fun subtractsHorizontalContentPaddingBeforeResolvingColumns() {
        RuntimeEnvironment.setQualifiers("w411dp-h891dp")
        // 340dp total - 40dp horizontal padding = 300dp available.
        // With minColumnWidth = 156dp and spacing = 10dp, 2 columns need 322dp -> resolves to 1 column.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.width(340.dp).height(600.dp)) {
                    ResponsiveLazyTileGrid(
                        minColumnWidth = 156.dp,
                        maxColumns = 4,
                        modifier = Modifier.fillMaxSize(),
                        gridModifier = Modifier.testTag("padded_lazy_grid"),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items((1..4).toList(), key = { "padded_$it" }) { idx ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp)
                                    .testTag("padded_tile_$idx"),
                            ) {
                                Text("Item $idx")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val first = composeRule.onNodeWithTag("padded_tile_1").getUnclippedBoundsInRoot()
        val second = composeRule.onNodeWithTag("padded_tile_2").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 1 column when horizontal contentPadding reduces available width below 2 columns",
            second.top >= first.bottom,
        )
    }
}
