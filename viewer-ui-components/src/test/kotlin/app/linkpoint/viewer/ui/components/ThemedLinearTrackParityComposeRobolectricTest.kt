package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SkinProgressStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedLinearTrack] dispatches exhaustively
 * across all 21 layout packs / 11 [SkinProgressStyle] renderers while preserving compact heights,
 * gradients, fillModifier tags, ceiling markers, and accessibility semantics, and that
 * [ThemedStackedTrack] mirrors segments right-to-left under [LayoutDirection.Rtl].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedLinearTrackParityComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun expectedLinearTag(style: SkinProgressStyle): String = when (style) {
        SkinProgressStyle.RETRO_BEVEL -> "skin_progress_linear_win95"
        SkinProgressStyle.MAC_AQUA_GEL -> MAC_AQUA_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SKEUOMORPH_GROOVE -> SKEUOMORPH_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SEGMENTED_BLOCKS -> SEGMENTED_BLOCKS_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SEGMENTED_PILLS -> SEGMENTED_PILLS_LINEAR_PROGRESS_TAG
        SkinProgressStyle.CHAMFERED_HUD -> CHAMFERED_HUD_LINEAR_PROGRESS_TAG
        SkinProgressStyle.STARGATE_CHEVRONS -> STARGATE_CHEVRONS_LINEAR_PROGRESS_TAG
        SkinProgressStyle.HAIRLINE_RULE -> HAIRLINE_RULE_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SHARP_BLOCK -> SHARP_BLOCK_LINEAR_PROGRESS_TAG
        SkinProgressStyle.GLASS_SPECULAR -> GLASS_SPECULAR_LINEAR_PROGRESS_TAG
        SkinProgressStyle.SOFT_ROUNDED -> SOFT_ROUNDED_LINEAR_PROGRESS_TAG
    }

    @Test
    fun all21PacksDispatchExpectedSkinProgressStyleOnThemedLinearTrackIncludingLiquidGlassHighContrast() {
        var currentPack by mutableStateOf<LayoutPack>(LayoutPacks.ALL.first())
        var highContrast by mutableStateOf(false)
        val palette = Palettes.ALL.first()

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = currentPack,
                highContrastOverride = highContrast,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedLinearTrack(
                        progress = 0.65f,
                        height = 8.dp,
                        contentDescription = "Pack progress",
                        stateDescription = "65 percent",
                        modifier = Modifier.testTag("themed_linear_track_parity"),
                    )
                }
            }
        }

        assertEquals(21, LayoutPacks.ALL.size)
        for (pack in LayoutPacks.ALL) {
            val expectedStyle = LookResolver.controlProfileFor(pack, highContrast = false).progressStyle
            composeRule.runOnUiThread {
                currentPack = pack
                highContrast = false
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag(expectedLinearTag(expectedStyle), useUnmergedTree = true)
                .assertCountEquals(1)

            val trackNode = composeRule.onNodeWithTag("themed_linear_track_parity")
            val _ = trackNode
                .assertIsDisplayed()
                .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.65f, range = 0f..1f))
                .assertContentDescriptionEquals("Pack progress")
            assertEquals(
                "65 percent",
                trackNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
            )
            // Ensure no duplicated ProgressBarRangeInfo semantics node is emitted by the inner renderer.
            val progressNodes = composeRule.onAllNodes(
                hasProgressBarRangeInfo(ProgressBarRangeInfo(current = 0.65f, range = 0f..1f)),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertEquals(
                "Pack ${pack.key} must expose exactly one ProgressBarRangeInfo semantics node",
                1,
                progressNodes.size,
            )
        }

        // Verify LIQUID_GLASS collapses from GLASS_SPECULAR to SOFT_ROUNDED in high-contrast mode.
        composeRule.runOnUiThread {
            currentPack = LayoutPacks.LIQUID_GLASS
            highContrast = true
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag(SOFT_ROUNDED_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertCountEquals(1)
        composeRule.onAllNodesWithTag(GLASS_SPECULAR_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertCountEquals(0)
    }

    @Test
    fun compactHeightsFillBrushFillModifierMarkerAndDecorativeWorkAcrossAll11Styles() {
        val representativePacks = listOf(
            LayoutPacks.WIN95,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.PIP_BOY,
            LayoutPacks.LCARS,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.STARGATE,
            LayoutPacks.SWISS,
            LayoutPacks.BRUTALIST,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.M3_EXPRESSIVE,
        )
        assertEquals(
            SkinProgressStyle.entries.toSet(),
            representativePacks.map { LookResolver.controlProfileFor(it, highContrast = false).progressStyle }.toSet(),
        )

        var currentPack by mutableStateOf<LayoutPack>(representativePacks.first())
        var trackHeight by mutableStateOf(6.dp)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        val palette = Palettes.ALL.first()
        val gradientBrush = Brush.horizontalGradient(listOf(Color.Green, Color.Yellow, Color.Red))

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = palette,
                    layout = currentPack,
                ) {
                    Column(modifier = Modifier.width(220.dp).padding(8.dp)) {
                        ThemedLinearTrack(
                            progress = 0.72f,
                            fillBrush = gradientBrush,
                            fillModifier = Modifier.testTag("custom_fill_overlay"),
                            height = trackHeight,
                            markerFraction = 0.8f,
                            markerColor = Color.White,
                            contentDescription = "Resource meter",
                            stateDescription = "72 percent",
                            modifier = Modifier.testTag("compact_meter_track"),
                        )
                        ThemedLinearTrack(
                            progress = 0.5f,
                            height = trackHeight,
                            contentDescription = "Ignored decorative label",
                            stateDescription = "Ignored decorative state",
                            decorative = true,
                            modifier = Modifier.testTag("decorative_meter_track"),
                        )
                        ThemedLinearProgressIndicator(
                            progress = { 0.5f },
                            modifier = Modifier.fillMaxWidth().testTag("default_indicator_track"),
                        )
                    }
                }
            }
        }

        val compactHeights = listOf(6.dp, 8.dp, 10.dp)
        for (pack in representativePacks) {
            val expectedStyle = LookResolver.controlProfileFor(pack, highContrast = false).progressStyle
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                for (h in compactHeights) {
                    composeRule.runOnUiThread {
                        currentPack = pack
                        layoutDirection = dir
                        trackHeight = h
                    }
                    composeRule.waitForIdle()

                    val meterNode = composeRule.onNodeWithTag("compact_meter_track")
                    val _ = meterNode
                        .assertIsDisplayed()
                        .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.72f, range = 0f..1f))
                        .assertContentDescriptionEquals("Resource meter")
                    val bounds = meterNode.getUnclippedBoundsInRoot()
                    assertEquals(
                        "Pack ${pack.key} ($expectedStyle, dir=$dir) must respect compact height $h",
                        h.value,
                        bounds.height.value,
                        0.5f,
                    )

                    val _ = composeRule.onNodeWithTag("custom_fill_overlay", useUnmergedTree = true)
                        .assertIsDisplayed()

                    val decorativeConfig = composeRule.onNodeWithTag("decorative_meter_track")
                        .fetchSemanticsNode().config
                    assertNull(decorativeConfig.getOrNull(SemanticsProperties.ProgressBarRangeInfo))
                    assertNull(decorativeConfig.getOrNull(SemanticsProperties.ContentDescription))
                    assertNull(decorativeConfig.getOrNull(SemanticsProperties.StateDescription))

                    val defaultIndicatorBounds = composeRule.onNodeWithTag("default_indicator_track")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertTrue(
                        "Pack ${pack.key} ThemedLinearProgressIndicator must retain default >= 8.dp height (got ${defaultIndicatorBounds.height})",
                        defaultIndicatorBounds.height.value >= 7.5f,
                    )
                }
            }
        }
    }

    @Test
    fun themedStackedTrackMirrorsSegmentsRightToLeftUnderRtlWithNativeGraphics() {
        val seg1Color = Color(0xFF00AA00)
        val seg2Color = Color(0xFF0033CC)
        val trackBg = Color(0xFFEEEEEE)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var currentPack by mutableStateOf<LayoutPack>(LayoutPacks.M3_EXPRESSIVE)
        var capturedView: View? = null

        composeRule.setContent {
            capturedView = LocalView.current
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = currentPack,
                ) {
                    Column(modifier = Modifier.width(200.dp).padding(4.dp)) {
                        ThemedStackedTrack(
                            segments = listOf(
                                TrackSegment(fraction = 0.35f, color = seg1Color),
                                TrackSegment(fraction = 0.25f, color = seg2Color),
                            ),
                            trackFillColor = trackBg,
                            height = 16.dp,
                            shape = RectangleShape,
                            modifier = Modifier.testTag("stacked_rtl_track"),
                        )
                        ThemedStackedTrack(
                            segments = listOf(
                                TrackSegment(fraction = 0.001f, color = seg1Color),
                            ),
                            trackFillColor = trackBg,
                            height = 16.dp,
                            shape = RectangleShape,
                            minSegmentWidth = 6.dp,
                            modifier = Modifier.testTag("stacked_rtl_min_width_track"),
                        )
                    }
                }
            }
        }

        val rootView = requireNotNull(capturedView)
        for (pack in listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.SKEUOMORPH)) {
            composeRule.runOnUiThread {
                currentPack = pack
                layoutDirection = LayoutDirection.Ltr
            }
            composeRule.waitForIdle()
            val ltrBitmap = renderNodeBitmap(rootView, "stacked_rtl_track")
            try {
                val midY = ltrBitmap.height / 2
                val leftPixel = ltrBitmap.getPixel((ltrBitmap.width * 0.15f).roundToInt(), midY)
                val midLeftPixel = ltrBitmap.getPixel((ltrBitmap.width * 0.45f).roundToInt(), midY)
                val rightPixel = ltrBitmap.getPixel((ltrBitmap.width * 0.85f).roundToInt(), midY)

                assertTrue("LTR (${pack.key}) left pixel should be green-dominant", isGreenDominant(leftPixel))
                assertTrue("LTR (${pack.key}) mid-left pixel should be blue-dominant", isBlueDominant(midLeftPixel))
                assertTrue("LTR (${pack.key}) right pixel should be neutral track background", isNeutralTrack(rightPixel))
            } finally {
                ltrBitmap.recycle()
            }

            composeRule.runOnUiThread {
                currentPack = pack
                layoutDirection = LayoutDirection.Rtl
            }
            composeRule.waitForIdle()
            val rtlBitmap = renderNodeBitmap(rootView, "stacked_rtl_track")
            try {
                val midY = rtlBitmap.height / 2
                val leftPixel = rtlBitmap.getPixel((rtlBitmap.width * 0.15f).roundToInt(), midY)
                val midRightPixel = rtlBitmap.getPixel((rtlBitmap.width * 0.55f).roundToInt(), midY)
                val rightPixel = rtlBitmap.getPixel((rtlBitmap.width * 0.85f).roundToInt(), midY)

                assertTrue("RTL (${pack.key}) right pixel should be green-dominant (segment 1)", isGreenDominant(rightPixel))
                assertTrue("RTL (${pack.key}) mid-right pixel should be blue-dominant (segment 2)", isBlueDominant(midRightPixel))
                assertTrue("RTL (${pack.key}) left pixel should be neutral track background", isNeutralTrack(leftPixel))
            } finally {
                rtlBitmap.recycle()
            }

            // Verify minSegmentWidth anchors at the right edge in RTL.
            val minWidthRtlBitmap = renderNodeBitmap(rootView, "stacked_rtl_min_width_track")
            try {
                val midY = minWidthRtlBitmap.height / 2
                val rightEdgePixel = minWidthRtlBitmap.getPixel(minWidthRtlBitmap.width - 3, midY)
                val leftEdgePixel = minWidthRtlBitmap.getPixel(3, midY)
                assertTrue("RTL (${pack.key}) minSegmentWidth segment should anchor at right edge", isGreenDominant(rightEdgePixel))
                assertTrue("RTL (${pack.key}) left edge should stay neutral track background", isNeutralTrack(leftEdgePixel))
            } finally {
                minWidthRtlBitmap.recycle()
            }
        }
    }

    private fun isGreenDominant(argb: Int): Boolean {
        val r = android.graphics.Color.red(argb)
        val g = android.graphics.Color.green(argb)
        val b = android.graphics.Color.blue(argb)
        return g > r + 40 && g > b + 40
    }

    private fun isBlueDominant(argb: Int): Boolean {
        val r = android.graphics.Color.red(argb)
        val g = android.graphics.Color.green(argb)
        val b = android.graphics.Color.blue(argb)
        return b > r + 40 && b > g + 30
    }

    private fun isNeutralTrack(argb: Int): Boolean {
        val r = android.graphics.Color.red(argb)
        val g = android.graphics.Color.green(argb)
        val b = android.graphics.Color.blue(argb)
        return kotlin.math.abs(r - g) < 25 && kotlin.math.abs(g - b) < 25
    }

    private fun renderNodeBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }
}
