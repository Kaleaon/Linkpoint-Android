package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedMotionTokens
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Compose Robolectric tests verifying that [DesktopOverflowChevronButton] snaps immediately
 * when reduced motion is active ([LocalReduceMotionPreference] or collapsed [LocalLinkpointMotion]),
 * animates smoothly when reduced motion is disabled, and clamps cleanly at scroll boundaries.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesktopOverflowStripComposeRobolectricTest {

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
                if (id != 0) id else FeatureWorldToolsR.string.world_world_adjusting
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun overflowChevronSnapsImmediatelyWhenLocalReduceMotionPreferenceEnabled() {
        val harness = setOverflowHarness(
            reduceMotionPreference = true,
            motionOverride = MotionResolver.resolve(MotionProfile.STANDARD),
        )

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag(END_CHEVRON_TAG).performClick()
            composeRule.mainClock.advanceTimeByFrame()

            assertEquals(harness.expectedStepPx, harness.scrollState.value)
            assertFalse(harness.scrollState.isScrollInProgress)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun overflowChevronSnapsImmediatelyWhenLinkpointMotionCollapsed() {
        val harness = setOverflowHarness(
            reduceMotionPreference = false,
            motionOverride = MotionResolver.collapsedFor(MotionProfile.STANDARD),
        )

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag(END_CHEVRON_TAG).performClick()
            composeRule.mainClock.advanceTimeByFrame()

            assertEquals(harness.expectedStepPx, harness.scrollState.value)
            assertFalse(harness.scrollState.isScrollInProgress)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun overflowChevronAnimatesScrollWhenReducedMotionDisabled() {
        val harness = setOverflowHarness(
            reduceMotionPreference = false,
            motionOverride = MotionResolver.resolve(MotionProfile.STANDARD),
        )

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag(END_CHEVRON_TAG).performClick()
            composeRule.mainClock.advanceTimeByFrame()

            assertTrue(
                "Expected animated scroll to remain below full step on first frame, got ${harness.scrollState.value}/${harness.expectedStepPx}",
                harness.scrollState.value < harness.expectedStepPx,
            )
        } finally {
            composeRule.mainClock.autoAdvance = true
        }

        composeRule.waitForIdle()
        assertEquals(harness.expectedStepPx, harness.scrollState.value)
    }

    @Test
    fun overflowChevronClampsAtStartAndEndBoundariesUnderReducedMotion() {
        val harness = setOverflowHarness(
            reduceMotionPreference = true,
            motionOverride = MotionResolver.resolve(MotionProfile.STANDARD),
            contentWidthDp = 400,
            viewportWidthDp = 200,
        )
        val maxScroll = harness.scrollState.maxValue
        assertTrue("Expected scrollable overflow, got maxValue=$maxScroll", maxScroll > 0)

        // Start boundary clamp at 0.
        val _ = composeRule.onNodeWithTag(START_CHEVRON_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(0, harness.scrollState.value)

        // First forward step moves by stepPx (clamped to maxScroll).
        val firstTarget = harness.expectedStepPx.coerceAtMost(maxScroll)
        val _ = composeRule.onNodeWithTag(END_CHEVRON_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(firstTarget, harness.scrollState.value)

        // Second forward step clamps cleanly at maxValue without exceeding bounds.
        val _ = composeRule.onNodeWithTag(END_CHEVRON_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(maxScroll, harness.scrollState.value)

        // Extra forward click at end stays clamped at maxValue.
        val _ = composeRule.onNodeWithTag(END_CHEVRON_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(maxScroll, harness.scrollState.value)

        // Stepping back from end decrements by stepPx (clamped to 0).
        val backTarget = (maxScroll - harness.expectedStepPx).coerceAtLeast(0)
        val _ = composeRule.onNodeWithTag(START_CHEVRON_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(backTarget, harness.scrollState.value)

        // Stepping back again clamps cleanly to 0.
        val _ = composeRule.onNodeWithTag(START_CHEVRON_TAG).performClick()
        composeRule.waitForIdle()
        assertEquals(0, harness.scrollState.value)
    }

    private fun setOverflowHarness(
        reduceMotionPreference: Boolean,
        motionOverride: ResolvedMotionTokens,
        contentWidthDp: Int = 1000,
        viewportWidthDp: Int = 200,
    ): OverflowHarness {
        lateinit var capturedScrollState: ScrollState
        var capturedStepPx = 0

        composeRule.setContent {
            val scrollState = rememberScrollState()
            capturedScrollState = scrollState
            capturedStepPx = with(LocalDensity.current) { 144.dp.roundToPx() }

            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotionPreference,
                    LocalLinkpointMotion provides motionOverride,
                ) {
                    Row {
                        DesktopOverflowChevronButton(
                            isStart = true,
                            isRtl = false,
                            scrollState = scrollState,
                            tint = Color.White,
                            useFlatWireframeOverflowChrome = false,
                            ruleWidth = 1.dp,
                            surfaceBackground = Color.Black,
                            testTag = START_CHEVRON_TAG,
                        )
                        Row(
                            modifier = Modifier
                                .width(viewportWidthDp.dp)
                                .height(36.dp)
                                .horizontalScroll(scrollState),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(contentWidthDp.dp)
                                    .height(36.dp),
                            )
                        }
                        DesktopOverflowChevronButton(
                            isStart = false,
                            isRtl = false,
                            scrollState = scrollState,
                            tint = Color.White,
                            useFlatWireframeOverflowChrome = false,
                            ruleWidth = 1.dp,
                            surfaceBackground = Color.Black,
                            testTag = END_CHEVRON_TAG,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected capturedStepPx > 0 and maxValue >= capturedStepPx",
            capturedStepPx > 0 && capturedScrollState.maxValue > 0,
        )
        return OverflowHarness(
            scrollState = capturedScrollState,
            expectedStepPx = capturedStepPx,
        )
    }

    private data class OverflowHarness(
        val scrollState: ScrollState,
        val expectedStepPx: Int,
    )

    private companion object {
        const val START_CHEVRON_TAG = "desktop_overflow_chevron_start"
        const val END_CHEVRON_TAG = "desktop_overflow_chevron_end"
    }
}
