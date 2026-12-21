package app.linkpoint.viewer.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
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
