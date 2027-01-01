package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoySegmentedBarRtlComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pipBoySegmentedBarPlacesDividersOnLogicalTrailingEdgeInRtlAndLtr() {
        val multiEntries = listOf(
            SubViewEntry(id = "first", label = "Stat"),
            SubViewEntry(id = "second", label = "Inv"),
            SubViewEntry(id = "third", label = "Data"),
        )
        val singleEntries = listOf(
            SubViewEntry(id = "only", label = "Solo"),
        )
        val scrollableEntries = listOf(
            SubViewEntry(id = "s0", label = "Status"),
            SubViewEntry(id = "s1", label = "Inventory"),
            SubViewEntry(id = "s2", label = "Radio"),
            SubViewEntry(id = "s3", label = "Map"),
            SubViewEntry(id = "s4", label = "Quests"),
        )

        var layoutDirection by mutableStateOf(LayoutDirection.Rtl)
        var selectedMulti by mutableStateOf("second")
        var selectedScroll by mutableStateOf("s1")
        var rootView: View? = null
        var expectedDividerColor: Color? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy_green"),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    rootView = LocalView.current
                    expectedDividerColor = resolveSegmentedSelectorVisualTokens(
                        look = LocalLinkpointLook.current,
                        colorScheme = MaterialTheme.colorScheme,
                        isLight = LocalLinkpoint.current.isLight,
                        trackOutline = LocalLinkpoint.current.trackOutline,
                        glassEnabled = false,
                    ).pipBoyDividerColor
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    ) {
                        ThemedSegmentedSubViewBar(
                            entries = multiEntries,
                            selectedId = selectedMulti,
                            onSelect = { selectedMulti = it },
                            scrollable = false,
                            testTagProvider = { "seg_multi_${it.id}" },
                        )
                        ThemedSegmentedSubViewBar(
                            entries = singleEntries,
                            selectedId = "only",
                            onSelect = {},
                            scrollable = false,
                            testTagProvider = { "seg_single_${it.id}" },
                        )
                        ThemedSegmentedSubViewBar(
                            entries = scrollableEntries,
                            selectedId = selectedScroll,
                            onSelect = { selectedScroll = it },
                            scrollable = true,
                            testTagProvider = { "seg_scroll_${it.id}" },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        val dividerArgb = requireNotNull(expectedDividerColor).toArgb()
        val rtlBitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(rtlBitmap))

        // RTL multi-tab: options[0] is on physical right, options[last] is on physical left.
        val rtlFirstBounds = composeRule.onNodeWithTag("seg_multi_first")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val rtlSecondBounds = composeRule.onNodeWithTag("seg_multi_second")
            .assertIsDisplayed()
            .assertIsSelected()
            .fetchSemanticsNode()
            .boundsInRoot
        val rtlThirdBounds = composeRule.onNodeWithTag("seg_multi_third")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "RTL multi-tab must place first tab right of second (first=$rtlFirstBounds second=$rtlSecondBounds)",
            rtlFirstBounds.left >= rtlSecondBounds.right - 1f,
        )
        assertTrue(
            "RTL multi-tab must place second tab right of third (second=$rtlSecondBounds third=$rtlThirdBounds)",
            rtlSecondBounds.left >= rtlThirdBounds.right - 1f,
        )

        val multiSampleY = ((rtlFirstBounds.top + rtlFirstBounds.bottom) / 2f).roundToInt()
        assertEquals(
            "RTL first tab must draw inter-tab divider on its physical left (logical trailing) edge",
            dividerArgb,
            rtlBitmap.getPixel(rtlFirstBounds.left.roundToInt(), multiSampleY),
        )
        assertNotEquals(
            "RTL first tab must not draw a stray divider on its physical outer right edge",
            dividerArgb,
            rtlBitmap.getPixel(rtlFirstBounds.right.roundToInt() - 1, multiSampleY),
        )
        assertNotEquals(
            "RTL last tab must not draw a divider on its physical outer left edge",
            dividerArgb,
            rtlBitmap.getPixel(rtlThirdBounds.left.roundToInt(), multiSampleY),
        )

        // RTL single-tab: no divider on either physical edge.
        val singleBounds = composeRule.onNodeWithTag("seg_single_only")
            .assertIsDisplayed()
            .assertIsSelected()
            .fetchSemanticsNode()
            .boundsInRoot
        val singleSampleY = ((singleBounds.top + singleBounds.bottom) / 2f).roundToInt()
        assertNotEquals(
            "RTL single-tab bar must not draw a divider on its physical left edge",
            dividerArgb,
            rtlBitmap.getPixel(singleBounds.left.roundToInt(), singleSampleY),
        )
        assertNotEquals(
            "RTL single-tab bar must not draw a divider on its physical right edge",
            dividerArgb,
            rtlBitmap.getPixel(singleBounds.right.roundToInt() - 1, singleSampleY),
        )

        // RTL scrollable: options[0] is right of options[1] via placeRelative, divider on physical left.
        val scrollFirstBounds = composeRule.onNodeWithTag("seg_scroll_s0")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val scrollSecondBounds = composeRule.onNodeWithTag("seg_scroll_s1")
            .assertIsDisplayed()
            .assertIsSelected()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "RTL scrollable bar must place s0 right of s1 (s0=$scrollFirstBounds s1=$scrollSecondBounds)",
            scrollFirstBounds.left >= scrollSecondBounds.right - 1f,
        )
        val scrollSampleY = ((scrollFirstBounds.top + scrollFirstBounds.bottom) / 2f).roundToInt()
        assertEquals(
            "RTL scrollable first tab must draw inter-tab divider on its physical left edge",
            dividerArgb,
            rtlBitmap.getPixel(scrollFirstBounds.left.roundToInt(), scrollSampleY),
        )
        assertNotEquals(
            "RTL scrollable first tab must not draw a stray divider on its physical outer right edge",
            dividerArgb,
            rtlBitmap.getPixel(scrollFirstBounds.right.roundToInt() - 1, scrollSampleY),
        )

        val screenshotDir = System.getenv("LINKPOINT_CAPTURE_SCREENSHOT_DIR")
        if (!screenshotDir.isNullOrBlank()) {
            val cropHeight = (scrollFirstBounds.bottom + 24f).roundToInt().coerceAtMost(rtlBitmap.height)
            val cropped = Bitmap.createBitmap(rtlBitmap, 0, 0, rtlBitmap.width, cropHeight)
            FileOutputStream(File(screenshotDir, "pipboy_segmented_bar_rtl.png")).use { out ->
                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }

        // Verify LTR remains unchanged: options[0] on physical left, divider on physical right edge.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Ltr }
        composeRule.waitForIdle()
        val ltrBitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(ltrBitmap))
        val ltrFirstBounds = composeRule.onNodeWithTag("seg_multi_first")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val ltrThirdBounds = composeRule.onNodeWithTag("seg_multi_third")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val ltrSampleY = ((ltrFirstBounds.top + ltrFirstBounds.bottom) / 2f).roundToInt()
        assertEquals(
            "LTR first tab must draw inter-tab divider on its physical right edge",
            dividerArgb,
            ltrBitmap.getPixel(ltrFirstBounds.right.roundToInt() - 1, ltrSampleY),
        )
        assertNotEquals(
            "LTR first tab must not draw a divider on its physical outer left edge",
            dividerArgb,
            ltrBitmap.getPixel(ltrFirstBounds.left.roundToInt(), ltrSampleY),
        )
        assertNotEquals(
            "LTR last tab must not draw a divider on its physical outer right edge",
            dividerArgb,
            ltrBitmap.getPixel(ltrThirdBounds.right.roundToInt() - 1, ltrSampleY),
        )

        if (!screenshotDir.isNullOrBlank()) {
            val cropHeight = (scrollFirstBounds.bottom + 24f).roundToInt().coerceAtMost(ltrBitmap.height)
            val cropped = Bitmap.createBitmap(ltrBitmap, 0, 0, ltrBitmap.width, cropHeight)
            FileOutputStream(File(screenshotDir, "pipboy_segmented_bar_ltr.png")).use { out ->
                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }

        // Interactive selection works cleanly.
        val _ = composeRule.onNodeWithTag("seg_multi_third").performClick()
        composeRule.waitForIdle()
        assertEquals("third", selectedMulti)
        val _ = composeRule.onNodeWithTag("seg_multi_third").assertIsSelected()
    }

    @Test
    fun resolvePipBoyTelemetryVisualIndexMirrorsInRtlAndWrapsIndices() {
        // activeIndex = 0
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(0, 8, LayoutDirection.Ltr))
        assertEquals(7, resolvePipBoyTelemetryVisualIndex(0, 8, LayoutDirection.Rtl))
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(0, 5, LayoutDirection.Ltr))
        assertEquals(4, resolvePipBoyTelemetryVisualIndex(0, 5, LayoutDirection.Rtl))

        // Middle indices (odd and even segment counts)
        assertEquals(2, resolvePipBoyTelemetryVisualIndex(2, 5, LayoutDirection.Ltr))
        assertEquals(2, resolvePipBoyTelemetryVisualIndex(2, 5, LayoutDirection.Rtl))
        assertEquals(1, resolvePipBoyTelemetryVisualIndex(1, 5, LayoutDirection.Ltr))
        assertEquals(3, resolvePipBoyTelemetryVisualIndex(1, 5, LayoutDirection.Rtl))
        assertEquals(3, resolvePipBoyTelemetryVisualIndex(3, 8, LayoutDirection.Ltr))
        assertEquals(4, resolvePipBoyTelemetryVisualIndex(3, 8, LayoutDirection.Rtl))

        // Negative indices wrap into 0 until segmentCount before RTL mirroring
        assertEquals(4, resolvePipBoyTelemetryVisualIndex(-1, 5, LayoutDirection.Ltr))
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(-1, 5, LayoutDirection.Rtl))
        assertEquals(3, resolvePipBoyTelemetryVisualIndex(-2, 5, LayoutDirection.Ltr))
        assertEquals(1, resolvePipBoyTelemetryVisualIndex(-2, 5, LayoutDirection.Rtl))
        assertEquals(4, resolvePipBoyTelemetryVisualIndex(-6, 5, LayoutDirection.Ltr))
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(-6, 5, LayoutDirection.Rtl))

        // Out-of-range positive indices wrap into 0 until segmentCount before RTL mirroring
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(5, 5, LayoutDirection.Ltr))
        assertEquals(4, resolvePipBoyTelemetryVisualIndex(5, 5, LayoutDirection.Rtl))
        assertEquals(1, resolvePipBoyTelemetryVisualIndex(9, 8, LayoutDirection.Ltr))
        assertEquals(6, resolvePipBoyTelemetryVisualIndex(9, 8, LayoutDirection.Rtl))

        // segmentCount = 1 always resolves to 0 in both directions
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(0, 1, LayoutDirection.Ltr))
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(0, 1, LayoutDirection.Rtl))
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(-3, 1, LayoutDirection.Ltr))
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(-3, 1, LayoutDirection.Rtl))
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(4, 1, LayoutDirection.Ltr))
        assertEquals(0, resolvePipBoyTelemetryVisualIndex(4, 1, LayoutDirection.Rtl))
    }

    @Test
    fun pipBoyHeaderTelemetryRuleMirrorsActiveSegmentInRtlAndPreservesLtr() {
        val segmentCount = 5
        val tabs = listOf(
            SubViewEntry(id = "0", label = "Move"),
            SubViewEntry(id = "1", label = "Camera"),
            SubViewEntry(id = "2", label = "Actions"),
            SubViewEntry(id = "3", label = "Voice"),
            SubViewEntry(id = "4", label = "Build"),
        )

        var layoutDirection by mutableStateOf(LayoutDirection.Rtl)
        var activeIndex by mutableIntStateOf(0)
        var rootView: View? = null
        var capturedDensity: Density? = null
        var expectedActiveColor: Color? = null
        var expectedIdleColor: Color? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy_green"),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    rootView = LocalView.current
                    capturedDensity = LocalDensity.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    val highContrast = LocalHighContrastEnabled.current
                    val surface = cs.surfaceContainerLow
                    val opaqueSurface = surface.copy(alpha = 1f)
                    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        highContrast = highContrast,
                    )
                    expectedActiveColor = resolvePipBoyTacticalAccentColor(
                        accentColor = cs.primary,
                        surfaceBackground = opaqueSurface,
                        highContrast = highContrast,
                    )
                    expectedIdleColor = ColorContrast.ensureMinContrast(
                        fg = contrastTokens.telemetryIdleBar,
                        bg = opaqueSurface,
                        minRatio = ColorContrast.chromeFloor(highContrast),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(opaqueSurface)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        PipBoyHeaderTelemetryRule(
                            activeIndex = activeIndex,
                            segmentCount = segmentCount,
                            accentColor = cs.primary,
                            surfaceBackground = surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .testTag("pipboy_telemetry_rule"),
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        ThemedSegmentedSubViewBar(
                            entries = tabs,
                            selectedId = activeIndex.toString(),
                            onSelect = { activeIndex = it.toInt() },
                            scrollable = false,
                            testTagProvider = { "telemetry_tab_${it.id}" },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        val density = requireNotNull(capturedDensity)
        val activeArgb = requireNotNull(expectedActiveColor).toArgb()
        val idleArgb = requireNotNull(expectedIdleColor).toArgb()
        assertNotEquals(
            "Active and idle Pip-Boy telemetry bar colors must be distinct",
            activeArgb,
            idleArgb,
        )

        val ruleBounds = composeRule.onNodeWithTag("pipboy_telemetry_rule")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val gapPx = with(density) { 3.dp.toPx() }
        val capWidthPx = with(density) { 2.dp.toPx() }
        val innerStartPx = capWidthPx + gapPx
        val innerWidthPx = (ruleBounds.width - (capWidthPx + gapPx) * 2f).coerceAtLeast(0f)
        val segWidthPx = ((innerWidthPx - gapPx * (segmentCount - 1)) / segmentCount).coerceAtLeast(2f)
        val sampleY = ((ruleBounds.top + ruleBounds.bottom) / 2f).roundToInt()

        fun segmentCenterX(physicalIndex: Int): Int = (ruleBounds.left + innerStartPx + physicalIndex * (segWidthPx + gapPx) + segWidthPx * 0.5f).roundToInt()

        fun captureBitmap(): Bitmap {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            return bitmap
        }

        // RTL activeIndex = 0: illuminates the physical rightmost bar (matching tab 0 on the right).
        val rtlZeroBitmap = captureBitmap()
        assertEquals(
            "RTL activeIndex = 0 must illuminate the physical rightmost segment",
            activeArgb,
            rtlZeroBitmap.getPixel(segmentCenterX(segmentCount - 1), sampleY),
        )
        assertEquals(
            "RTL activeIndex = 0 must keep the physical leftmost segment idle",
            idleArgb,
            rtlZeroBitmap.getPixel(segmentCenterX(0), sampleY),
        )

        val screenshotDir = System.getenv("LINKPOINT_CAPTURE_SCREENSHOT_DIR")
        val lastTabBounds = composeRule.onNodeWithTag("telemetry_tab_0")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        if (!screenshotDir.isNullOrBlank()) {
            val cropHeight = (lastTabBounds.bottom + 16f).roundToInt().coerceAtMost(rtlZeroBitmap.height)
            val cropped = Bitmap.createBitmap(rtlZeroBitmap, 0, 0, rtlZeroBitmap.width, cropHeight)
            FileOutputStream(File(screenshotDir, "pipboy_telemetry_rule_rtl.png")).use { out ->
                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }

        // RTL activeIndex = 1: active bar moves one slot leftward from the right edge.
        composeRule.runOnIdle { activeIndex = 1 }
        composeRule.waitForIdle()
        val rtlOneBitmap = captureBitmap()
        assertEquals(
            "RTL activeIndex = 1 must illuminate the second segment from the physical right",
            activeArgb,
            rtlOneBitmap.getPixel(segmentCenterX(segmentCount - 2), sampleY),
        )
        assertEquals(
            "RTL activeIndex = 1 must dim the physical rightmost segment",
            idleArgb,
            rtlOneBitmap.getPixel(segmentCenterX(segmentCount - 1), sampleY),
        )

        // LTR activeIndex = 0: illuminates the physical leftmost bar (matching tab 0 on the left).
        composeRule.runOnIdle {
            layoutDirection = LayoutDirection.Ltr
            activeIndex = 0
        }
        composeRule.waitForIdle()
        val ltrZeroBitmap = captureBitmap()
        assertEquals(
            "LTR activeIndex = 0 must illuminate the physical leftmost segment",
            activeArgb,
            ltrZeroBitmap.getPixel(segmentCenterX(0), sampleY),
        )
        assertEquals(
            "LTR activeIndex = 0 must keep the physical rightmost segment idle",
            idleArgb,
            ltrZeroBitmap.getPixel(segmentCenterX(segmentCount - 1), sampleY),
        )

        if (!screenshotDir.isNullOrBlank()) {
            val cropHeight = (lastTabBounds.bottom + 16f).roundToInt().coerceAtMost(ltrZeroBitmap.height)
            val cropped = Bitmap.createBitmap(ltrZeroBitmap, 0, 0, ltrZeroBitmap.width, cropHeight)
            FileOutputStream(File(screenshotDir, "pipboy_telemetry_rule_ltr.png")).use { out ->
                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
    }
}
