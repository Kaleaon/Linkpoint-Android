package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose UI test verifying that all ten camera preset [ThemedButton]
 * controls in [CameraTrackpadPane] render complete, readable, non-ellipsized, non-overlapping
 * labels at 200% font scale on a 360dp viewport while preserving 48dp minimum touch targets.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp")
class FontScaleScreenReflowComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.alt_monitor_accept
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun collectTextLayouts(
        node: SemanticsNode,
        out: MutableList<TextLayoutResult> = mutableListOf(),
    ): List<TextLayoutResult> {
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        if (action != null) {
            val results = mutableListOf<TextLayoutResult>()
            if (action(results)) {
                out.addAll(results)
            }
        }
        for (child in node.children) {
            val _ = collectTextLayouts(child, out)
        }
        return out
    }

    private fun assertReadableNonEllipsizedControl(tag: String): DpRect {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)

        val semanticsNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = collectTextLayouts(semanticsNode)
        assertTrue("Expected text layout inside $tag", layouts.isNotEmpty())
        for (layout in layouts) {
            val text = layout.layoutInput.text.text
            assertFalse("Expected zero didOverflowHeight for '$text' in $tag", layout.didOverflowHeight)
            for (line in 0 until layout.lineCount) {
                assertFalse(
                    "Expected line $line of '$text' in $tag not to be ellipsized",
                    layout.isLineEllipsized(line),
                )
                assertFalse(
                    "Expected line $line of '$text' in $tag not to clip horizontally (lineRight=${layout.getLineRight(line)}, width=${layout.size.width})",
                    layout.getLineRight(line) > layout.size.width.toFloat() + 0.5f,
                )
            }
        }
        return node.getUnclippedBoundsInRoot()
    }

    private fun assertNoOverlap(boundsByTag: Map<String, DpRect>, tolerance: Dp = 1.dp) {
        val entries = boundsByTag.entries.toList()
        for (i in entries.indices) {
            for (j in i + 1 until entries.size) {
                val (tagA, a) = entries[i]
                val (tagB, b) = entries[j]
                val horizontalOverlap = a.left < b.right - tolerance && b.left < a.right - tolerance
                val verticalOverlap = a.top < b.bottom - tolerance && b.top < a.bottom - tolerance
                assertFalse(
                    "Controls '$tagA' ($a) and '$tagB' ($b) overlap at 200% font scale",
                    horizontalOverlap && verticalOverlap,
                )
            }
        }
    }

    @Test
    fun cameraTrackpadPresetButtonsRenderReadableLabelsWithoutOverlapAt200PercentFontScale() {
        val cameraRig = CameraRig()
        val driveState = TouchCockpitDriveState(
            isConnected = true,
            isSeated = false,
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(
                        modifier = Modifier
                            .width(360.dp)
                            .fillMaxSize(),
                    ) {
                        CameraTrackpadPane(
                            cameraRig = cameraRig,
                            bodyYawRadiansProvider = { 0f },
                            showWornHuds = true,
                            worldKeyboardFocusActive = false,
                            driveState = driveState,
                            driveCallbacks = TouchCockpitDriveCallbacks(),
                            driveInteractions = TouchCockpitDriveInteractions(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val tags = listOf(
            "world_touch_cockpit_orbit_left",
            "world_touch_cockpit_orbit_right",
            "world_touch_cockpit_orbit_up",
            "world_touch_cockpit_orbit_down",
            "world_touch_cockpit_zoom_in",
            "world_touch_cockpit_zoom_out",
            "world_touch_cockpit_preset_behind",
            "world_touch_cockpit_preset_front",
            "world_touch_cockpit_preset_overhead",
            "world_touch_cockpit_preset_reset",
        )
        tags.forEach { assertReadableNonEllipsizedControl(it) }
        val bounds = tags.associateWith { composeRule.onNodeWithTag(it).getUnclippedBoundsInRoot() }
        assertNoOverlap(bounds)
    }
}
