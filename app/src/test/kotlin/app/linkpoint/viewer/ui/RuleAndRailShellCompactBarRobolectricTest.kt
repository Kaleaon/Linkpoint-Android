package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import app.linkpoint.viewer.uistate.R as UiStateR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class RuleAndRailShellCompactBarRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        selectedDestination: NavDestination = NavDestination.WORLD,
        viewportWidthDp: Dp = 360.dp,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 1,200",
        isWide = false,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selectedDestination,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        telemetry = null,
    )

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compact360dpDefaultFontScale_keepsEqualWeightSlotsWithoutOverflowScroll() {
        RuntimeEnvironment.setFontScale(1.0f)
        val palette = Palettes.ALL.first { it.key == "deco" }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.0f)) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LEFT_RAIL,
                            state = makeState(viewportWidthDp = 360.dp),
                        ) {
                            Text("RuleAndRail Default")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_rule_rail_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()

        val defaultCompactItems = NavigationLayoutProjection.DEFAULT.compactItems
        val tabWidths = defaultCompactItems.map { dest ->
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} must honor 48.dp minimum touch target width (got ${bounds.width})",
                bounds.width >= 48.dp,
            )
            assertTrue(
                "Tab ${dest.testTagKey} must honor 48.dp minimum touch target height (got ${bounds.height})",
                bounds.height >= 48.dp,
            )
            bounds.width.value
        }
        val minWidth = tabWidths.minOrNull() ?: 0f
        val maxWidth = tabWidths.maxOrNull() ?: 0f
        assertTrue(
            "Default 360dp 1.0x English tabs must keep equal-weight slots (widths=$tabWidths)",
            abs(maxWidth - minWidth) <= 2f,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactElevatedFontScale_activatesHorizontalScrollWithoutEllipsisAndMatchesFadeColor() {
        RuntimeEnvironment.setFontScale(1.5f)
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.ALL.first { it.key == "deco" }
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
        var selected by mutableStateOf(NavDestination.WORLD)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.RULE_RAIL,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LEFT_RAIL,
                            state = makeState(
                                selectedDestination = selected,
                                viewportWidthDp = 360.dp,
                            ),
                        ) {
                            Text("RuleAndRail Overflow")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val barBounds = composeRule.onNodeWithTag("shell_rule_rail_bar").getUnclippedBoundsInRoot()
        val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
        val _ = overflowEndNode.assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

        val inventoryTag = "nav_tab_${NavDestination.INVENTORY.testTagKey}"
        val inventoryNode = composeRule.onNodeWithTag(inventoryTag).fetchSemanticsNode()
        assertEquals(
            listOf(context.getString(UiStateR.string.tab_inventory).uppercase()),
            inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        val inventoryTextNode = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_rule_rail_bar")) and
                hasAnyAncestor(hasTestTag(inventoryTag)) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true,
        )
        val textLayouts = mutableListOf<TextLayoutResult>()
        val getLayoutAction = inventoryTextNode.fetchSemanticsNode().config
            .getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue(getLayoutAction?.invoke(textLayouts) == true)
        assertEquals(TextOverflow.Clip, textLayouts.first().layoutInput.overflow)
        assertFalse(
            "Scrollable uppercase tab label must not visually overflow or clip",
            textLayouts.first().hasVisualOverflow,
        )

        val rootView = requireNotNull(hostView) { "Compose host view must be attached" }
        val overflowRect = overflowEndNode.fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(rootView.width, rootView.height, Bitmap.Config.ARGB_8888)
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val sampleX = (overflowRect.left + overflowRect.width * 0.88f)
            .roundToInt()
            .coerceIn(0, fullBitmap.width - 1)
        val sampleY = (overflowRect.top + overflowRect.height * 0.2f)
            .roundToInt()
            .coerceIn(0, fullBitmap.height - 1)
        val sampledColor = Color(fullBitmap.getPixel(sampleX, sampleY))
        fullBitmap.recycle()

        val distToContainerLow = colorDistance(sampledColor, scheme.surfaceContainerLow)
        val distToSurface = colorDistance(sampledColor, scheme.surface)
        assertTrue(
            "Compact bar overflow fade pixel ($sampledColor) must match surfaceContainerLow " +
                "(${scheme.surfaceContainerLow}, dist=$distToContainerLow) closer than surface " +
                "(${scheme.surface}, dist=$distToSurface)",
            distToContainerLow <= 0.08f && distToContainerLow <= distToSurface,
        )

        val lastTab = NavigationLayoutProjection.DEFAULT.compactItems.last()
        composeRule.runOnUiThread { selected = lastTab }
        composeRule.waitForIdle()

        val lastTabBounds = composeRule.onNodeWithTag("nav_tab_${lastTab.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Selected off-screen tab must honor 48.dp minimum touch target width (got ${lastTabBounds.width})",
            lastTabBounds.width >= 48.dp,
        )
        assertTrue(
            "Selected off-screen tab ($lastTabBounds) must be brought into view inside compact bar ($barBounds)",
            lastTabBounds.left >= barBounds.left - 1.dp && lastTabBounds.right <= barBounds.right + 1.dp,
        )
    }

    private fun colorDistance(a: Color, b: Color): Float {
        val dr = a.red - b.red
        val dg = a.green - b.green
        val db = a.blue - b.blue
        return sqrt(dr * dr + dg * dg + db * db)
    }
}
