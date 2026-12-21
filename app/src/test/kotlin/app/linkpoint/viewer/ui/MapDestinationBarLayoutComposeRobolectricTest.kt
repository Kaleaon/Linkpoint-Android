package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose layout tests verifying [MapDestinationBar] stacks the SLurl field
 * above wrapping Find and Go actions on narrow widths (220dp split pane, 308dp phone) and high font
 * scales (>= 1.3f, up to 2.0f), while keeping the single-row layout on wide viewports at standard
 * font scale.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h1200dp", application = TestLinkpointApp::class)
class MapDestinationBarLayoutComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val densityPacks = listOf(
        LayoutPacks.TERMINAL, // STANDARD
        LayoutPacks.M3_EXPRESSIVE, // COMFORTABLE
    )

    private fun renderDestinationBar(
        viewportWidth: Dp,
        fontScale: Float = 1.0f,
        layoutPack: LayoutPack = LayoutPacks.TERMINAL,
        destination: String = "Ahern/128/128/30",
        destinationError: String? = null,
        isConnected: Boolean = true,
        isSearching: Boolean = false,
        onDestinationChange: (String) -> Unit = {},
        onCopySlurl: () -> Unit = {},
        onFind: () -> Unit = {},
        onTeleport: () -> Unit = {},
    ) {
        val parsed = SlurlParser.parse(destination)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = layoutPack,
                ) {
                    Box(modifier = Modifier.width(viewportWidth)) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            MapDestinationBar(
                                destination = destination,
                                onDestinationChange = onDestinationChange,
                                parsedDestination = parsed,
                                destinationError = destinationError,
                                isConnected = isConnected,
                                isSearching = isSearching,
                                onCopySlurl = onCopySlurl,
                                onFind = onFind,
                                onTeleport = onTeleport,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun splitPane220DpStacksInputFullWidthAboveActionsAcrossDensities() {
        val viewportWidth = 220.dp
        var activePack by mutableStateOf(LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Box(modifier = Modifier.width(viewportWidth)) {
                    MapDestinationBar(
                        destination = "Ahern/128/128/30",
                        onDestinationChange = {},
                        parsedDestination = SlurlParser.parse("Ahern/128/128/30"),
                        destinationError = null,
                        isConnected = true,
                        isSearching = false,
                        onCopySlurl = {},
                        onFind = {},
                        onTeleport = {},
                    )
                }
            }
        }

        for (pack in densityPacks) {
            activePack = pack
            composeRule.waitForIdle()

            val inputBounds = composeRule.onNodeWithTag("map_destination_input").getUnclippedBoundsInRoot()
            val copyBounds = composeRule.onNodeWithTag("map_copy_slurl", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val findBounds = composeRule.onNodeWithTag("map_find_button").getUnclippedBoundsInRoot()
            val goBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

            assertTrue(
                "${pack.name}: input width (${inputBounds.width}) should fill 220dp split pane",
                inputBounds.width >= viewportWidth - 2.dp,
            )
            assertTrue("${pack.name}: input right (${inputBounds.right}) must fit within $viewportWidth", inputBounds.right <= viewportWidth + 0.5.dp)
            assertTrue("${pack.name}: copy button height (${copyBounds.height}) must be >= 48.dp", copyBounds.height >= 48.dp)

            assertTrue(
                "${pack.name}: Find (${findBounds.top}) must be stacked below input (${inputBounds.bottom})",
                findBounds.top >= inputBounds.bottom - 0.5.dp,
            )
            assertTrue(
                "${pack.name}: Go (${goBounds.top}) must be stacked below input (${inputBounds.bottom})",
                goBounds.top >= inputBounds.bottom - 0.5.dp,
            )

            for ((label, bounds) in listOf("Find" to findBounds, "Go" to goBounds)) {
                assertTrue("${pack.name}: $label height (${bounds.height}) must be >= 48.dp", bounds.height >= 48.dp)
                assertTrue("${pack.name}: $label left (${bounds.left}) must be >= 0.dp", bounds.left >= -0.5.dp)
                assertTrue("${pack.name}: $label right (${bounds.right}) must fit within $viewportWidth", bounds.right <= viewportWidth + 0.5.dp)
            }
        }
    }

    @Test
    fun compactPhone308DpStacksInputFullWidthAboveActions() {
        val viewportWidth = 308.dp
        renderDestinationBar(
            viewportWidth = viewportWidth,
            fontScale = 1.0f,
            layoutPack = LayoutPacks.M3_EXPRESSIVE,
        )

        val inputBounds = composeRule.onNodeWithTag("map_destination_input").getUnclippedBoundsInRoot()
        val findBounds = composeRule.onNodeWithTag("map_find_button").getUnclippedBoundsInRoot()
        val goBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        assertTrue("Input width (${inputBounds.width}) should fill 308dp phone width", inputBounds.width >= viewportWidth - 2.dp)
        assertTrue("Find (${findBounds.top}) must be stacked below input (${inputBounds.bottom})", findBounds.top >= inputBounds.bottom - 0.5.dp)
        assertTrue("Go (${goBounds.top}) must be stacked below input (${inputBounds.bottom})", goBounds.top >= inputBounds.bottom - 0.5.dp)
        assertTrue("Find height (${findBounds.height}) must be >= 48.dp", findBounds.height >= 48.dp)
        assertTrue("Go height (${goBounds.height}) must be >= 48.dp", goBounds.height >= 48.dp)
        assertTrue("Find right (${findBounds.right}) must fit within $viewportWidth", findBounds.right <= viewportWidth + 0.5.dp)
        assertTrue("Go right (${goBounds.right}) must fit within $viewportWidth", goBounds.right <= viewportWidth + 0.5.dp)
    }

    @Test
    fun wideViewportAtStandardFontScaleKeepsSingleRowLayout() {
        val viewportWidth = 480.dp
        renderDestinationBar(
            viewportWidth = viewportWidth,
            fontScale = 1.0f,
            layoutPack = LayoutPacks.TERMINAL,
        )

        val inputBounds = composeRule.onNodeWithTag("map_destination_input").getUnclippedBoundsInRoot()
        val findBounds = composeRule.onNodeWithTag("map_find_button").getUnclippedBoundsInRoot()
        val goBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        assertTrue(
            "Find (${findBounds.left}) should sit to the right of input (${inputBounds.right}) on wide viewport",
            findBounds.left >= inputBounds.right - 0.5.dp,
        )
        assertTrue(
            "Go (${goBounds.left}) should sit to the right of Find (${findBounds.right}) on wide viewport",
            goBounds.left >= findBounds.right - 0.5.dp,
        )
        assertTrue(
            "Find (${findBounds.top}) should vertically overlap input (${inputBounds.top}..${inputBounds.bottom}) in single row",
            findBounds.top < inputBounds.bottom && findBounds.bottom > inputBounds.top,
        )
        assertTrue("Input width (${inputBounds.width}) should remain wide on 480dp viewport", inputBounds.width >= 200.dp)
        assertTrue("Find height (${findBounds.height}) must be >= 48.dp", findBounds.height >= 48.dp)
        assertTrue("Go height (${goBounds.height}) must be >= 48.dp", goBounds.height >= 48.dp)
        assertTrue("Go right (${goBounds.right}) must fit within $viewportWidth", goBounds.right <= viewportWidth + 0.5.dp)
    }

    @Test
    fun wideViewportAtHighFontScaleStacksInputAboveActions() {
        val viewportWidth = 480.dp
        renderDestinationBar(
            viewportWidth = viewportWidth,
            fontScale = 1.3f,
            layoutPack = LayoutPacks.TERMINAL,
        )

        val inputBounds = composeRule.onNodeWithTag("map_destination_input").getUnclippedBoundsInRoot()
        val findBounds = composeRule.onNodeWithTag("map_find_button").getUnclippedBoundsInRoot()
        val goBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        assertTrue("Input width (${inputBounds.width}) should fill $viewportWidth at 1.3x font scale", inputBounds.width >= viewportWidth - 2.dp)
        assertTrue("Find (${findBounds.top}) must stack below input (${inputBounds.bottom}) at 1.3x font scale", findBounds.top >= inputBounds.bottom - 0.5.dp)
        assertTrue("Go (${goBounds.top}) must stack below input (${inputBounds.bottom}) at 1.3x font scale", goBounds.top >= inputBounds.bottom - 0.5.dp)
        assertTrue("Find height (${findBounds.height}) must be >= 48.dp", findBounds.height >= 48.dp)
        assertTrue("Go height (${goBounds.height}) must be >= 48.dp", goBounds.height >= 48.dp)
    }

    @Test
    @Config(sdk = [35], qualifiers = "fr-w600dp-h1200dp", application = TestLinkpointApp::class)
    fun narrowSplitPaneAt200PercentFrenchWithErrorWrapsButtonsWithinViewport() {
        val viewportWidth = 220.dp
        renderDestinationBar(
            viewportWidth = viewportWidth,
            fontScale = 2.0f,
            layoutPack = LayoutPacks.M3_EXPRESSIVE,
            destination = "invalid slurl ???",
            destinationError = "Format SLurl non valide",
        )

        val _ = composeRule.onNodeWithTag("map_destination_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_find_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_teleport_button").assertIsDisplayed()

        val inputBounds = composeRule.onNodeWithTag("map_destination_input").getUnclippedBoundsInRoot()
        val findBounds = composeRule.onNodeWithTag("map_find_button").getUnclippedBoundsInRoot()
        val goBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        assertTrue("Input width (${inputBounds.width}) should fill 220dp viewport", inputBounds.width >= viewportWidth - 2.dp)
        assertTrue("Find (${findBounds.top}) must sit below input+error (${inputBounds.bottom})", findBounds.top >= inputBounds.bottom - 0.5.dp)
        assertTrue("Go (${goBounds.top}) must sit below input+error (${inputBounds.bottom})", goBounds.top >= inputBounds.bottom - 0.5.dp)
        val separatedHorizontally = goBounds.left >= findBounds.right - 0.5.dp
        val wrappedVertically = goBounds.top >= findBounds.bottom - 0.5.dp
        assertTrue(
            "Find ($findBounds) and Go ($goBounds) must not overlap",
            separatedHorizontally || wrappedVertically,
        )
        assertTrue("Find height (${findBounds.height}) must be >= 48.dp", findBounds.height >= 48.dp)
        assertTrue("Go height (${goBounds.height}) must be >= 48.dp", goBounds.height >= 48.dp)
        assertTrue("Find right (${findBounds.right}) must fit within $viewportWidth", findBounds.right <= viewportWidth + 0.5.dp)
        assertTrue("Go right (${goBounds.right}) must fit within $viewportWidth", goBounds.right <= viewportWidth + 0.5.dp)
    }

    @Test
    @Config(sdk = [35], qualifiers = "fr-w600dp-h1200dp", application = TestLinkpointApp::class)
    fun constrainedWidthAt200PercentFrenchWrapsGoOntoSecondActionLine() {
        val viewportWidth = 120.dp
        renderDestinationBar(
            viewportWidth = viewportWidth,
            fontScale = 2.0f,
            layoutPack = LayoutPacks.M3_EXPRESSIVE,
            destination = "Ahern/128/128/30",
        )

        val findBounds = composeRule.onNodeWithTag("map_find_button").getUnclippedBoundsInRoot()
        val goBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected ThemedFlowActionRow to wrap Go ($goBounds) below Find ($findBounds) at $viewportWidth 2.0x French",
            goBounds.top >= findBounds.bottom - 0.5.dp,
        )
        assertTrue("Find height (${findBounds.height}) must be >= 48.dp", findBounds.height >= 48.dp)
        assertTrue("Go height (${goBounds.height}) must be >= 48.dp", goBounds.height >= 48.dp)
        assertTrue("Find right (${findBounds.right}) must fit within $viewportWidth", findBounds.right <= viewportWidth + 0.5.dp)
        assertTrue("Go right (${goBounds.right}) must fit within $viewportWidth", goBounds.right <= viewportWidth + 0.5.dp)
    }

    @Test
    fun destinationBarPreservesCallbacksInStackedLayout() {
        var typed = "Ahern"
        var copyCount = 0
        var findCount = 0
        var teleportCount = 0

        renderDestinationBar(
            viewportWidth = 220.dp,
            fontScale = 1.0f,
            destination = typed,
            onDestinationChange = { typed = it },
            onCopySlurl = { copyCount++ },
            onFind = { findCount++ },
            onTeleport = { teleportCount++ },
        )

        val _ = composeRule.onNodeWithTag("map_copy_slurl", useUnmergedTree = true).performClick()
        val _ = composeRule.onNodeWithTag("map_find_button").performClick()
        val _ = composeRule.onNodeWithTag("map_teleport_button").performClick()
        composeRule.onNodeWithTag("map_destination_input").performTextInput("/128")

        assertEquals(1, copyCount)
        assertEquals(1, findCount)
        assertEquals(1, teleportCount)
        assertTrue("Expected text input callback to fire, got '$typed'", typed.contains("/128"))
    }
}
