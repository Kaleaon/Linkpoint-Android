package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Native-graphics Compose draw tests verifying that [Modifier.themedInteractiveStateOverlay]
 * preserves the full 1 dp (standard) and 2 dp (High Contrast) border stroke thickness inside
 * clipped rectangle, rounded, generic (chamfered), and undersized containers.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedInteractiveStateOverlayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testTokens(): ThemedControlStateTokens {
        val cs = buildLinkpointColorScheme(Palettes.byKey("midnight"), LayoutPacks.M3_EXPRESSIVE)
        val lp = buildLinkpointExtraColors(Palettes.byKey("midnight"), LayoutPacks.M3_EXPRESSIVE)
        val look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, cs, lp)
        return ThemedControlStateTokens.resolve(look, cs, lp.trackFill).copy(
            hoveredSurfaceOverlayColor = Color(0x2000FF00),
            hoveredBorderColor = Color(0xFFFF0000),
            pressedSurfaceOverlayColor = Color(0x2000FF00),
            pressedBorderColor = Color(0xFFFF0000),
        )
    }

    private fun captureNodeBitmap(hostView: View, tag: String): Bitmap {
        val full = Bitmap.createBitmap(
            hostView.width.coerceAtLeast(1),
            hostView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            hostView.draw(Canvas(full))
        }
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val left = bounds.left.roundToInt().coerceIn(0, full.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, full.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, full.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, full.height - top)
        return Bitmap.createBitmap(full, left, top, width, height)
    }

    private fun isCloseColor(actual: Color, expected: Color, tolerance: Float = 0.08f): Boolean = abs(actual.red - expected.red) <= tolerance &&
        abs(actual.green - expected.green) <= tolerance &&
        abs(actual.blue - expected.blue) <= tolerance

    private fun assertFullVisibleBorderThickness(
        bitmap: Bitmap,
        expectedStrokePx: Int,
        borderColor: Color,
        label: String,
    ) {
        val midX = bitmap.width / 2
        val midY = bitmap.height / 2

        for (offset in 0 until expectedStrokePx) {
            val topPixel = Color(bitmap.getPixel(midX, offset))
            val bottomPixel = Color(bitmap.getPixel(midX, bitmap.height - 1 - offset))
            val leftPixel = Color(bitmap.getPixel(offset, midY))
            val rightPixel = Color(bitmap.getPixel(bitmap.width - 1 - offset, midY))

            assertTrue(
                "$label top edge pixel at y=$offset expected border $borderColor, got $topPixel",
                isCloseColor(topPixel, borderColor),
            )
            assertTrue(
                "$label bottom edge pixel at offset=$offset expected border $borderColor, got $bottomPixel",
                isCloseColor(bottomPixel, borderColor),
            )
            assertTrue(
                "$label left edge pixel at x=$offset expected border $borderColor, got $leftPixel",
                isCloseColor(leftPixel, borderColor),
            )
            assertTrue(
                "$label right edge pixel at offset=$offset expected border $borderColor, got $rightPixel",
                isCloseColor(rightPixel, borderColor),
            )
        }

        // Just inside the stroke (plus 1px margin for AA), the pixel must show the interior fill, not the border.
        val interiorPixel = Color(bitmap.getPixel(midX, expectedStrokePx + 2))
        assertTrue(
            "$label interior pixel at y=${expectedStrokePx + 2} should not be border color $borderColor (got $interiorPixel)",
            !isCloseColor(interiorPixel, borderColor),
        )
    }

    @Test
    fun clippedRectangleRoundedAndGenericShapesRetainFull1dpAnd2dpBorders() {
        RuntimeEnvironment.setQualifiers("+xhdpi")
        val tokens = testTokens()
        val borderColor = tokens.hoveredBorderColor
        val shapes: List<Pair<String, Shape>> = listOf(
            "rect" to RectangleShape,
            "rounded" to RoundedCornerShape(10.dp),
            "chamfered" to ChamferedCornerShape(8.dp),
        )
        val widths: List<Pair<String, Dp>> = listOf(
            "1dp" to 1.dp,
            "2dp" to 2.dp,
        )
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            Column(
                modifier = Modifier.background(Color(0xFF101820)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((shapeName, shape) in shapes) {
                    for ((widthName, borderWidth) in widths) {
                        Box(
                            modifier = Modifier
                                .size(width = 64.dp, height = 40.dp)
                                .clip(shape)
                                .background(Color(0xFF101820))
                                .themedInteractiveStateOverlay(
                                    tokens = tokens,
                                    shape = shape,
                                    enabled = true,
                                    hovered = true,
                                    borderWidth = borderWidth,
                                    drawBorder = true,
                                )
                                .testTag("${shapeName}_$widthName"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // At 2x density: 1.dp = 2px, 2.dp = 4px.
        // Without half-stroke insetting, a clipped container only shows 1px for 1.dp and 2px for 2.dp.
        for ((shapeName, _) in shapes) {
            val bitmap1dp = captureNodeBitmap(hostView, "${shapeName}_1dp")
            assertFullVisibleBorderThickness(
                bitmap = bitmap1dp,
                expectedStrokePx = 2,
                borderColor = borderColor,
                label = "$shapeName 1dp",
            )

            val bitmap2dp = captureNodeBitmap(hostView, "${shapeName}_2dp")
            assertFullVisibleBorderThickness(
                bitmap = bitmap2dp,
                expectedStrokePx = 4,
                borderColor = borderColor,
                label = "$shapeName 2dp",
            )
        }
    }

    @Test
    fun clippedUndersizedContainersAndHighContrastThemedInteractiveStateRenderSafely() {
        RuntimeEnvironment.setQualifiers("+xhdpi")
        val tokens = testTokens()
        lateinit var hostView: View
        var expectedHcBorderColor = Color.Unspecified
        val interactionSource = MutableInteractionSource()

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("midnight"),
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrastOverride = true,
            ) {
                val hcTokens = rememberThemedControlStateTokens()
                expectedHcBorderColor = hcTokens.hoveredBorderColor
                val hcSource = remember { interactionSource }
                Column(
                    modifier = Modifier.background(Color(0xFF000000)).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Undersized 1.dp x 1.dp clipped box with 2.dp border must fall back cleanly without crashing.
                    Box(
                        modifier = Modifier
                            .size(1.dp)
                            .clip(RectangleShape)
                            .background(Color(0xFF101820))
                            .themedInteractiveStateOverlay(
                                tokens = tokens,
                                shape = RectangleShape,
                                enabled = true,
                                pressed = true,
                                borderWidth = 2.dp,
                                drawBorder = true,
                            )
                            .testTag("undersized_clipped"),
                    )
                    // High Contrast clipped control using Modifier.themedInteractiveState (2.dp borderWidth from LookResolver).
                    Box(
                        modifier = Modifier
                            .size(width = 64.dp, height = 40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF000000))
                            .themedInteractiveState(
                                interactionSource = hcSource,
                                enabled = true,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .testTag("hc_clipped_control"),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(interactionSource.tryEmit(HoverInteraction.Enter()))
        composeRule.waitForIdle()

        val undersizedBitmap = captureNodeBitmap(hostView, "undersized_clipped")
        assertEquals(2, undersizedBitmap.width)
        assertEquals(2, undersizedBitmap.height)

        val hcBitmap = captureNodeBitmap(hostView, "hc_clipped_control")
        assertFullVisibleBorderThickness(
            bitmap = hcBitmap,
            expectedStrokePx = 4,
            borderColor = expectedHcBorderColor,
            label = "High Contrast themedInteractiveState 2dp",
        )
    }
}
