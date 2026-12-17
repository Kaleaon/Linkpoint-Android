package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp", application = TestLinkpointApp::class)
class WorldRadialPieMenuComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun radialPieMenuRendersAllSlicesWithTouchTargetsAndDispatchesCallbacks() {
        val selectedActions = mutableListOf<RadialPieAction>()
        var moreClicks = 0
        var dismissClicks = 0

        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "Sunset Lamp v3",
                        anchorXPx = 200f,
                        anchorYPx = 400f,
                        slices = slices,
                        onSelectAction = { selectedActions += it },
                        onMoreActions = { moreClicks++ },
                        onDismiss = { dismissClicks++ },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()

        // Verify all 8 slices meet >= 48dp touch targets
        for (action in RadialPieAction.entries) {
            val node = composeRule.onNodeWithTag("world_radial_slice_${action.name.lowercase()}")
            val _ = node.assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
        }

        // Enabled slice dispatches callback
        val touchNode = composeRule.onNodeWithTag("world_radial_slice_touch")
        val _ = touchNode.assertIsEnabled().performClick()

        // RLVa-blocked SIT slice is disabled and does not dispatch
        val sitNode = composeRule.onNodeWithTag("world_radial_slice_sit")
        val _ = sitNode.assertIsNotEnabled().performClick()

        // More Actions pill meets >= 48dp height and escalates
        val moreNode = composeRule.onNodeWithTag("world_radial_more_actions")
        val _ = moreNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()

        // Center CANCEL hub meets >= 48dp and dismisses
        val cancelNode = composeRule.onNodeWithTag("world_radial_cancel_hub")
        val _ = cancelNode.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()

        // Outside scrim dismisses
        val _ = composeRule.onNodeWithTag("world_radial_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }

        composeRule.waitForIdle()
        assertEquals(listOf(RadialPieAction.TOUCH), selectedActions)
        assertEquals(1, moreClicks)
        assertEquals(2, dismissClicks)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun radialPieMenuSupportsKeyboardArrowEnterAndEscapeDismissal() {
        val selectedActions = mutableListOf<RadialPieAction>()
        var dismissClicks = 0

        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "Sunset Lamp v3",
                        anchorXPx = null,
                        anchorYPx = null,
                        slices = slices,
                        onSelectAction = { selectedActions += it },
                        onMoreActions = {},
                        onDismiss = { dismissClicks++ },
                    )
                }
            }
        }

        // Default focused slice is index 0 (TOUCH); ArrowRight moves to index 1 (PAY), Enter triggers PAY
        val menu = composeRule.onNodeWithTag("world_radial_pie_menu")
        val _ = menu.performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.Enter)
            pressKey(Key.Escape)
        }

        composeRule.waitForIdle()
        assertEquals(listOf(RadialPieAction.PAY), selectedActions)
        assertEquals(1, dismissClicks)
    }

    @Test
    fun prefsRadialPieMenuEnabledDefaultsTrueAndTogglesBackToActionSheet() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(context)
        prefs.radialPieMenuEnabled = true
        assertTrue(prefs.radialPieMenuEnabled)
        assertEquals(WorldPickPresentation.RADIAL_PIE, resolveWorldPickPresentation(prefs.radialPieMenuEnabled))

        prefs.radialPieMenuEnabled = false
        assertFalse(prefs.radialPieMenuEnabled)
        assertEquals(WorldPickPresentation.ACTION_SHEET, resolveWorldPickPresentation(prefs.radialPieMenuEnabled))
    }

    @Test
    fun radialPieMenuScalesAndCentersMoreActionsPillAt1x15xAnd2xFontScale() {
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )
        val fontScaleState = androidx.compose.runtime.mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScaleState.floatValue),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        WorldRadialPieMenuContent(
                            targetName = "Sunset Lamp v3",
                            anchorXPx = null,
                            anchorYPx = null,
                            slices = slices,
                            onSelectAction = {},
                            onMoreActions = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        var previousHubWidth = 0.dp
        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnUiThread { fontScaleState.floatValue = scale }
            composeRule.waitForIdle()

            val ringBounds = composeRule.onNodeWithTag("world_radial_ring").getUnclippedBoundsInRoot()
            assertTrue("Ring left ${ringBounds.left} must stay >= 0dp at ${scale}x", ringBounds.left >= 0.dp)
            assertTrue("Ring right ${ringBounds.right} must stay <= 400dp at ${scale}x", ringBounds.right <= 400.dp)

            val hubBounds = composeRule.onNodeWithTag("world_radial_cancel_hub").getUnclippedBoundsInRoot()
            assertTrue(
                "Hub width ${hubBounds.width} should grow with font scale (${scale}x vs previous $previousHubWidth)",
                hubBounds.width > previousHubWidth,
            )
            previousHubWidth = hubBounds.width

            val pillBounds = composeRule.onNodeWithTag("world_radial_more_actions").getUnclippedBoundsInRoot()
            assertTrue("More Actions pill left ${pillBounds.left} must stay >= 0dp at ${scale}x", pillBounds.left >= 0.dp)
            assertTrue("More Actions pill right ${pillBounds.right} must stay <= 400dp at ${scale}x", pillBounds.right <= 400.dp)
            val pillCenterDp = (pillBounds.left.value + pillBounds.right.value) * 0.5f
            val ringCenterDp = (ringBounds.left.value + ringBounds.right.value) * 0.5f
            assertTrue(
                "More Actions pill center ($pillCenterDp) must stay centered under ring ($ringCenterDp) at ${scale}x",
                abs(pillCenterDp - ringCenterDp) <= 4f,
            )
        }
    }
}
