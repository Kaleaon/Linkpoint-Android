package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SegmentedMeterTest {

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
        assertTrue(cyber.cornerSizeDp >= 2.dp)

        val stargate = resolveSegmentedMeterGeometry(LayoutPacks.STARGATE, LayoutPacks.STARGATE.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.CHAMFER, stargate.cornerStyle)
        assertTrue(stargate.cornerSizeDp >= 2.dp)

        val metro = resolveSegmentedMeterGeometry(LayoutPacks.METRO, LayoutPacks.METRO.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.SHARP, metro.cornerStyle)
        assertEquals(0.dp, metro.cornerSizeDp)

        val polished = resolveSegmentedMeterGeometry(LayoutPacks.POLISHED, LayoutPacks.POLISHED.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.ROUNDED, polished.cornerStyle)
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
}
