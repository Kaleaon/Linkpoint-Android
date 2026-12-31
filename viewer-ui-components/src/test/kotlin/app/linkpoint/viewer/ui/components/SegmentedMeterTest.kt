package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.resolveChamferedRectVertices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SegmentedMeterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun higherIsBetterResolvesNominalWarningCriticalAndMutedStates() {
        val nominal = resolveSegmentedMeterState(
            value = 44.5f,
            min = 0f,
            max = 45f,
            segments = 15,
            isLive = true,
            higherIsBetter = true,
            warnThreshold = 35f,
            criticalThreshold = 20f,
        )
        assertEquals(SegmentedMeterTone.NOMINAL, nominal.tone)
        assertEquals(15, nominal.filledSegments)

        val warning = resolveSegmentedMeterState(
            value = 30f,
            min = 0f,
            max = 45f,
            segments = 15,
            isLive = true,
            higherIsBetter = true,
            warnThreshold = 35f,
            criticalThreshold = 20f,
        )
        assertEquals(SegmentedMeterTone.WARNING, warning.tone)
        assertEquals(10, warning.filledSegments)

        val critical = resolveSegmentedMeterState(
            value = 15f,
            min = 0f,
            max = 45f,
            segments = 15,
            isLive = true,
            higherIsBetter = true,
            warnThreshold = 35f,
            criticalThreshold = 20f,
        )
        assertEquals(SegmentedMeterTone.CRITICAL, critical.tone)
        assertEquals(5, critical.filledSegments)

        // C.17: stale non-live sample keeps last-known segment count but drops alert tone to MUTED.
        val stale = resolveSegmentedMeterState(
            value = 44.5f,
            min = 0f,
            max = 45f,
            segments = 15,
            isLive = false,
            higherIsBetter = true,
            warnThreshold = 35f,
            criticalThreshold = 20f,
        )
        assertEquals(SegmentedMeterTone.MUTED, stale.tone)
        assertEquals(15, stale.filledSegments)
    }

    @Test
    fun lowerIsBetterResolvesNominalWarningCriticalAndNullStates() {
        val nominal = resolveSegmentedMeterState(
            value = 45f,
            min = 0f,
            max = 500f,
            segments = 15,
            isLive = true,
            higherIsBetter = false,
            warnThreshold = 250f,
            criticalThreshold = 400f,
        )
        assertEquals(SegmentedMeterTone.NOMINAL, nominal.tone)

        val warning = resolveSegmentedMeterState(
            value = 300f,
            min = 0f,
            max = 500f,
            segments = 15,
            isLive = true,
            higherIsBetter = false,
            warnThreshold = 250f,
            criticalThreshold = 400f,
        )
        assertEquals(SegmentedMeterTone.WARNING, warning.tone)
        assertEquals(9, warning.filledSegments)

        val critical = resolveSegmentedMeterState(
            value = 450f,
            min = 0f,
            max = 500f,
            segments = 15,
            isLive = true,
            higherIsBetter = false,
            warnThreshold = 250f,
            criticalThreshold = 400f,
        )
        assertEquals(SegmentedMeterTone.CRITICAL, critical.tone)

        val absent = resolveSegmentedMeterState(
            value = null,
            min = 0f,
            max = 500f,
            segments = 15,
            isLive = true,
            higherIsBetter = false,
            warnThreshold = 250f,
            criticalThreshold = 400f,
        )
        assertEquals(SegmentedMeterTone.MUTED, absent.tone)
        assertEquals(0, absent.filledSegments)
        assertNull(absent.clampedValue)
    }

    @Test
    fun cornerRadiusAdaptsToCornerProfile() {
        assertEquals(0.dp, resolveSegmentedMeterCornerRadiusDp(CornerProfile.SHARP, 8.dp))
        assertEquals(2.dp, resolveSegmentedMeterCornerRadiusDp(CornerProfile.ROUNDED, 8.dp))
        assertEquals(4.dp, resolveSegmentedMeterCornerRadiusDp(CornerProfile.PILLED, 8.dp))
    }

    @Test
    fun geometryResolverPrioritizesChamferBeforeCornerProfile() {
        val cyber = resolveSegmentedMeterGeometry(LayoutPacks.CYBERPUNK, LayoutPacks.CYBERPUNK.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.CHAMFER, cyber.cornerStyle)
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, cyber.chamferMode)
        assertTrue(cyber.cornerSizeDp >= 2.dp)

        val stargate = resolveSegmentedMeterGeometry(LayoutPacks.STARGATE, LayoutPacks.STARGATE.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.CHAMFER, stargate.cornerStyle)
        assertEquals(ChamferMode.SYMMETRIC_FOUR_CORNER, stargate.chamferMode)
        assertTrue(stargate.cornerSizeDp >= 2.dp)

        val metro = resolveSegmentedMeterGeometry(LayoutPacks.METRO, LayoutPacks.METRO.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.SHARP, metro.cornerStyle)
        assertEquals(ChamferMode.NONE, metro.chamferMode)
        assertEquals(0.dp, metro.cornerSizeDp)

        val polished = resolveSegmentedMeterGeometry(LayoutPacks.POLISHED, LayoutPacks.POLISHED.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.ROUNDED, polished.cornerStyle)
        assertEquals(ChamferMode.NONE, polished.chamferMode)
        assertEquals(2.dp, polished.cornerSizeDp)
    }

    @Test
    fun geometryResolverPreservesSharpMicroRadiiForPressTerminalAndPipBoy() {
        assertEquals(2.dp, resolveSegmentedMeterCornerRadiusDp(CornerProfile.SHARP, 8.dp, sharpCornerRadius = 2.dp))
        assertEquals(1.dp, resolveSegmentedMeterCornerRadiusDp(CornerProfile.SHARP, 2.dp, sharpCornerRadius = 2.dp))

        for (pack in listOf(LayoutPacks.PRESS, LayoutPacks.PIP_BOY, LayoutPacks.TERMINAL)) {
            val geometry = resolveSegmentedMeterGeometry(pack, pack.cornerProfile, 8.dp)
            assertEquals("${pack.key} should render micro-rounded ticks", SegmentedMeterCornerStyle.ROUNDED, geometry.cornerStyle)
            assertEquals("${pack.key} should cap micro-radius at 2.dp", 2.dp, geometry.cornerSizeDp)
        }

        for (pack in listOf(LayoutPacks.METRO, LayoutPacks.WINAMP)) {
            val geometry = resolveSegmentedMeterGeometry(pack, pack.cornerProfile, 8.dp)
            assertEquals("${pack.key} should render strict 0.dp sharp ticks", SegmentedMeterCornerStyle.SHARP, geometry.cornerStyle)
            assertEquals(0.dp, geometry.cornerSizeDp)
        }

        val cyberpunk = resolveSegmentedMeterGeometry(LayoutPacks.CYBERPUNK, LayoutPacks.CYBERPUNK.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.CHAMFER, cyberpunk.cornerStyle)
        assertTrue(cyberpunk.cornerSizeDp >= 2.dp)
    }

    @Test
    fun composableRendersUnderCyberpunkAndStargatePreservingSemantics() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                SegmentedMeter(
                    value = 36.0f,
                    min = 0f,
                    max = 45f,
                    segments = 15,
                    isLive = true,
                    higherIsBetter = true,
                    warnThreshold = 35f,
                    criticalThreshold = 20f,
                    contentDescription = "Simulator FPS: 36.0 of 45.0",
                    modifier = Modifier.testTag("chamfer_segmented_meter"),
                )
            }
        }

        val cyberNode = composeRule.onNodeWithTag("chamfer_segmented_meter")
        val _ = cyberNode.assertIsDisplayed()
        val _ = cyberNode.assertContentDescriptionEquals("Simulator FPS: 36.0 of 45.0")
        val _ = cyberNode.assertRangeInfoEquals(ProgressBarRangeInfo(36.0f, 0f..45f, 15))

        composeRule.runOnUiThread { layoutPack = LayoutPacks.STARGATE }
        composeRule.waitForIdle()

        val stargateNode = composeRule.onNodeWithTag("chamfer_segmented_meter")
        val _ = stargateNode.assertIsDisplayed()
        val _ = stargateNode.assertContentDescriptionEquals("Simulator FPS: 36.0 of 45.0")
        val _ = stargateNode.assertRangeInfoEquals(ProgressBarRangeInfo(36.0f, 0f..45f, 15))
    }

    @Test
    fun composableExposesProgressBarRangeInfoAndContentDescription() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SegmentedMeter(
                    value = 42.0f,
                    min = 0f,
                    max = 45f,
                    segments = 15,
                    isLive = true,
                    higherIsBetter = true,
                    warnThreshold = 35f,
                    criticalThreshold = 20f,
                    contentDescription = "Simulator FPS: 42.0 of 45.0",
                    modifier = Modifier.testTag("test_segmented_meter"),
                )
            }
        }

        val node = composeRule.onNodeWithTag("test_segmented_meter")
        val _ = node.assertIsDisplayed()
        val _ = node.assertContentDescriptionEquals("Simulator FPS: 42.0 of 45.0")
        val _ = node.assertRangeInfoEquals(ProgressBarRangeInfo(42.0f, 0f..45f, 15))
    }

    @Test
    fun segmentPlacementMirrorsCoordinatesInRtlForPartialEmptyAndFullFills() {
        val segments = 15
        val blockWidth = 10f
        val gap = 2f
        val stride = blockWidth + gap

        val partialState = resolveSegmentedMeterState(value = 15f, min = 0f, max = 45f, segments = segments)
        assertEquals(5, partialState.filledSegments)

        val ltrLefts = List(segments) { i ->
            resolveSegmentedMeterSegmentLeftPx(
                logicalIndex = i,
                segments = segments,
                blockWidthPx = blockWidth,
                gapPx = gap,
                isRtl = false,
            )
        }
        val rtlLefts = List(segments) { i ->
            resolveSegmentedMeterSegmentLeftPx(
                logicalIndex = i,
                segments = segments,
                blockWidthPx = blockWidth,
                gapPx = gap,
                isRtl = true,
            )
        }

        // Partial fill: active segments occupy the leftmost slots in LTR and the rightmost slots in RTL.
        val ltrActiveLefts = ltrLefts.take(partialState.filledSegments)
        val ltrInactiveLefts = ltrLefts.drop(partialState.filledSegments)
        assertEquals(listOf(0f, stride, 2f * stride, 3f * stride, 4f * stride), ltrActiveLefts)
        assertTrue(ltrActiveLefts.max() < ltrInactiveLefts.min())

        val rtlActiveLefts = rtlLefts.take(partialState.filledSegments)
        val rtlInactiveLefts = rtlLefts.drop(partialState.filledSegments)
        assertEquals(
            listOf(14f * stride, 13f * stride, 12f * stride, 11f * stride, 10f * stride),
            rtlActiveLefts,
        )
        assertTrue(rtlActiveLefts.min() > rtlInactiveLefts.max())

        // Empty fill: zero active segments, full slot set mirrored cleanly.
        val emptyState = resolveSegmentedMeterState(value = 0f, min = 0f, max = 45f, segments = segments)
        assertEquals(0, emptyState.filledSegments)
        assertEquals(ltrLefts.reversed(), rtlLefts)

        // Full fill: all segments active, RTL visits the exact same slot positions in reverse order.
        val fullState = resolveSegmentedMeterState(value = 45f, min = 0f, max = 45f, segments = segments)
        assertEquals(segments, fullState.filledSegments)
        assertEquals(ltrLefts.toSet(), rtlLefts.toSet())
        assertEquals(0f, rtlLefts.last(), 0.0001f)
        assertEquals((segments - 1) * stride, rtlLefts.first(), 0.0001f)
    }

    @Test
    fun segmentPlacementHandlesSingleSegmentAndNarrowClampedWidthInLtrAndRtl() {
        assertEquals(
            0f,
            resolveSegmentedMeterSegmentLeftPx(
                logicalIndex = 0,
                segments = 1,
                blockWidthPx = 40f,
                gapPx = 2f,
                isRtl = false,
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            resolveSegmentedMeterSegmentLeftPx(
                logicalIndex = 0,
                segments = 1,
                blockWidthPx = 40f,
                gapPx = 2f,
                isRtl = true,
            ),
            0.0001f,
        )

        val segments = 6
        val clampedBlockWidth = 1f
        val gap = 2f
        val ltrNarrow = List(segments) { i ->
            resolveSegmentedMeterSegmentLeftPx(i, segments, clampedBlockWidth, gap, isRtl = false)
        }
        val rtlNarrow = List(segments) { i ->
            resolveSegmentedMeterSegmentLeftPx(i, segments, clampedBlockWidth, gap, isRtl = true)
        }
        assertTrue(rtlNarrow.all { it >= 0f })
        assertEquals(ltrNarrow.reversed(), rtlNarrow)
        assertEquals(ltrNarrow.max(), rtlNarrow.max(), 0.0001f)
    }

    @Test
    fun composableRendersUnderCyberpunkInRtlPreservingSemantics() {
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = LayoutPacks.CYBERPUNK) {
                    SegmentedMeter(
                        value = 30.0f,
                        min = 0f,
                        max = 45f,
                        segments = 15,
                        isLive = true,
                        higherIsBetter = true,
                        warnThreshold = 35f,
                        criticalThreshold = 20f,
                        contentDescription = "Simulator FPS: 30.0 of 45.0",
                        modifier = Modifier.testTag("rtl_cyberpunk_segmented_meter"),
                    )
                }
            }
        }

        val rtlNode = composeRule.onNodeWithTag("rtl_cyberpunk_segmented_meter")
        val _ = rtlNode.assertIsDisplayed()
        val _ = rtlNode.assertContentDescriptionEquals("Simulator FPS: 30.0 of 45.0")
        val _ = rtlNode.assertRangeInfoEquals(ProgressBarRangeInfo(30.0f, 0f..45f, 15))
    }

    @Test
    fun chamferedSegmentVerticesDistinguishCyberpunkLtrRtlAndStargateSymmetric() {
        val cyber = resolveSegmentedMeterGeometry(LayoutPacks.CYBERPUNK, LayoutPacks.CYBERPUNK.cornerProfile, 8.dp)
        val stargate = resolveSegmentedMeterGeometry(LayoutPacks.STARGATE, LayoutPacks.STARGATE.cornerProfile, 8.dp)

        val cyberLtr = resolveChamferedRectVertices(
            left = 0f,
            top = 0f,
            width = 16f,
            height = 8f,
            cutPx = 2f,
            chamferMode = cyber.chamferMode,
            layoutDirection = LayoutDirection.Ltr,
        )
        val cyberRtl = resolveChamferedRectVertices(
            left = 0f,
            top = 0f,
            width = 16f,
            height = 8f,
            cutPx = 2f,
            chamferMode = cyber.chamferMode,
            layoutDirection = LayoutDirection.Rtl,
        )
        val stargateLtr = resolveChamferedRectVertices(
            left = 0f,
            top = 0f,
            width = 16f,
            height = 8f,
            cutPx = 2f,
            chamferMode = stargate.chamferMode,
            layoutDirection = LayoutDirection.Ltr,
        )
        val stargateRtl = resolveChamferedRectVertices(
            left = 0f,
            top = 0f,
            width = 16f,
            height = 8f,
            cutPx = 2f,
            chamferMode = stargate.chamferMode,
            layoutDirection = LayoutDirection.Rtl,
        )

        assertEquals(6, cyberLtr.size)
        assertEquals(6, cyberRtl.size)
        assertTrue(Offset(0f, 0f) in cyberLtr)
        assertFalse(Offset(16f, 0f) in cyberLtr)
        assertTrue(Offset(16f, 0f) in cyberRtl)
        assertFalse(Offset(0f, 0f) in cyberRtl)

        assertEquals(8, stargateLtr.size)
        assertEquals(stargateLtr, stargateRtl)
    }

    @Test
    fun capacitySegmentedMeterResolvesNominalWarningCriticalAndMutedStates() {
        val nominal = resolveCapacitySegmentedMeterState(ratio = 0.69f, segments = 24)
        assertEquals(SegmentedMeterTone.NOMINAL, nominal.tone)
        assertEquals(17, nominal.filledSegments)

        val warningBoundary = resolveCapacitySegmentedMeterState(ratio = 0.70f, segments = 24)
        assertEquals(SegmentedMeterTone.WARNING, warningBoundary.tone)
        assertEquals(17, warningBoundary.filledSegments)

        val warningUpper = resolveCapacitySegmentedMeterState(ratio = 0.89f, segments = 24)
        assertEquals(SegmentedMeterTone.WARNING, warningUpper.tone)

        val criticalBoundary = resolveCapacitySegmentedMeterState(ratio = 0.90f, segments = 24)
        assertEquals(SegmentedMeterTone.CRITICAL, criticalBoundary.tone)
        assertEquals(22, criticalBoundary.filledSegments)

        val criticalFull = resolveCapacitySegmentedMeterState(ratio = 1.0f, segments = 10)
        assertEquals(SegmentedMeterTone.CRITICAL, criticalFull.tone)
        assertEquals(10, criticalFull.filledSegments)

        val absent = resolveCapacitySegmentedMeterState(ratio = null, segments = 24)
        assertEquals(SegmentedMeterTone.MUTED, absent.tone)
        assertEquals(0, absent.filledSegments)
        assertNull(absent.clampedValue)

        val nonFinite = resolveCapacitySegmentedMeterState(ratio = Float.NaN, segments = 24)
        assertEquals(SegmentedMeterTone.MUTED, nonFinite.tone)
        assertEquals(0, nonFinite.filledSegments)
        assertNull(nonFinite.clampedValue)

        val stale = resolveCapacitySegmentedMeterState(ratio = 0.82f, segments = 24, isLive = false)
        assertEquals(SegmentedMeterTone.MUTED, stale.tone)
        assertEquals(20, stale.filledSegments)
    }

    @Test
    fun capacitySegmentedMeterExposesStateDescriptionAcrossSharpRoundedPilledAndChamferedPacks() {
        val packs = listOf(
            LayoutPacks.METRO,
            LayoutPacks.POLISHED,
            LayoutPacks.LCARS,
            LayoutPacks.CYBERPUNK,
        )
        var activePack by mutableStateOf(packs.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                CapacitySegmentedMeter(
                    ratio = 0.82f,
                    segments = 24,
                    contentDescription = "Parcel prim usage",
                    stateDescription = "1,842 of 2,250 prims (82%)",
                    modifier = Modifier.testTag("capacity_segmented_meter"),
                )
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            val node = composeRule.onNodeWithTag("capacity_segmented_meter")
            val _ = node.assertIsDisplayed()
            val _ = node.assertContentDescriptionEquals("Parcel prim usage")
            val _ = node.assertRangeInfoEquals(ProgressBarRangeInfo(0.82f, 0f..1f, 24))
            val _ = node.assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    "1,842 of 2,250 prims (82%)",
                ),
            )
        }
    }
}
