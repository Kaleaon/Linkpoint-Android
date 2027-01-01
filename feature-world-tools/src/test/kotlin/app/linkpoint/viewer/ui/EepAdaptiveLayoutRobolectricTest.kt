package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.min

/**
 * Robolectric tests verifying that `EepDayCycleTimelineCard` adapts its time-axis tick density
 * under compact widths / large font scales (`00:00`, `12:00`, `24:00`) while keeping all five
 * ticks (`00:00`, `06:00`, `12:00`, `18:00`, `24:00`) on wide layouts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w600dp-h800dp-port")
class EepAdaptiveLayoutRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    @Test
    fun timelineRendersThreeCompactTicksAt320dp() {
        renderTimeline(width = 320.dp, fontScale = 1.0f)
        val _ = composeRule.onNodeWithText("00:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("12:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("24:00").assertIsDisplayed()
        composeRule.onNodeWithText("06:00").assertDoesNotExist()
        composeRule.onNodeWithText("18:00").assertDoesNotExist()
    }

    @Test
    fun timelineRendersFiveTicksAtWideWidth() {
        renderTimeline(width = 560.dp, fontScale = 1.0f)
        val _ = composeRule.onNodeWithText("00:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("06:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("12:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("18:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("24:00").assertIsDisplayed()
    }

    @Test
    fun timelineFallsBackToThreeCompactTicksAtLargeFontScale() {
        renderTimeline(width = 560.dp, fontScale = 1.5f)
        val _ = composeRule.onNodeWithText("00:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("12:00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("24:00").assertIsDisplayed()
        composeRule.onNodeWithText("06:00").assertDoesNotExist()
        composeRule.onNodeWithText("18:00").assertDoesNotExist()
    }

    @Test
    fun timelineActionButtonsMaintain48dpTargetsAt320dpWidth() {
        renderTimeline(width = 320.dp, fontScale = 1.0f)
        val addBounds = composeRule.onNodeWithTag("eep_keyframe_add")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val loadBounds = composeRule.onNodeWithTag("eep_keyframe_load")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val deleteBounds = composeRule.onNodeWithTag("eep_keyframe_delete")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected FlowRow buttons to wrap across rows at 320dp instead of squeezing onto one line",
            deleteBounds.top > addBounds.top || loadBounds.top > addBounds.top,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun timelineDpadCaptureSupportsT9PlayCycleAndNudgeActions() {
        var playToggles = 0
        val selectedIndices = mutableListOf<Int>()
        val movedKeyframes = mutableListOf<Pair<Int, Float>>()
        val baseDraft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0)
            .let { initial ->
                var d = initial
                if (d.trackKeyframeFractions(d.selectedTrack).size < 2) {
                    d = d.addKeyframeAt(0.25).addKeyframeAt(0.75)
                }
                d.selectKeyframe(0)
            }
        val fractions = baseDraft.trackKeyframeFractions(baseDraft.selectedTrack)
        assertTrue("Expected at least 2 keyframes on track", fractions.size >= 2)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Surface {
                        Box(modifier = Modifier.width(320.dp)) {
                            EepDayCycleTimelineCard(
                                draft = baseDraft,
                                isPlaying = false,
                                working = false,
                                envLockedByRlva = false,
                                onTogglePlay = { playToggles++ },
                                onScrub = {},
                                onSelectKeyframe = { selectedIndices += it },
                                onMoveKeyframe = { idx, frac -> movedKeyframes += idx to frac },
                                onAddKeyframe = {},
                                onLoadAssetToKeyframe = {},
                                onDeleteKeyframe = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val track = composeRule.onNodeWithTag("eep_day_timeline_track")
        val _ = track.requestFocus()
        composeRule.waitForIdle()

        // Enter capture mode.
        val _ = track.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(0, playToggles)

        // Primary activation keys toggle playback.
        val activationKeys = listOf(
            Key.Five,
            Key.DirectionCenter,
            Key.Enter,
            Key.NumPadEnter,
            Key.Spacebar,
            Key.ButtonA,
        )
        for (key in activationKeys) {
            val _ = track.performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
        assertEquals(activationKeys.size, playToggles)

        // Cycle keyframes via DirectionUp, DirectionDown, Key.One, Key.Three.
        val _ = track.performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionUp)
            pressKey(Key.Three)
            pressKey(Key.One)
        }
        composeRule.waitForIdle()
        assertEquals(
            listOf(1, fractions.lastIndex, 1, fractions.lastIndex),
            selectedIndices,
        )

        // Nudge selected keyframe via Key.Four and Key.Six.
        val _ = track.performKeyInput {
            pressKey(Key.Four)
            pressKey(Key.Six)
        }
        composeRule.waitForIdle()
        assertEquals(2, movedKeyframes.size)
        assertEquals(0, movedKeyframes[0].first)
        assertEquals((fractions[0] - 0.02f).coerceIn(0f, 1f), movedKeyframes[0].second, 0.001f)
        assertEquals(0, movedKeyframes[1].first)
        assertEquals((fractions[0] + 0.02f).coerceIn(0f, 1f), movedKeyframes[1].second, 0.001f)
    }

    @Test
    fun timelineTrackRegistersCapSafeSystemGestureExclusionAndClearsOnDismiss() {
        var hostView: View? = null
        var showTimeline by mutableStateOf(true)

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Surface {
                        if (showTimeline) {
                            Box(modifier = Modifier.width(360.dp)) {
                                EepDayCycleTimelineCard(
                                    draft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0),
                                    isPlaying = false,
                                    working = false,
                                    envLockedByRlva = false,
                                    onTogglePlay = {},
                                    onScrub = {},
                                    onSelectKeyframe = {},
                                    onMoveKeyframe = { _, _ -> },
                                    onAddKeyframe = {},
                                    onLoadAssetToKeyframe = {},
                                    onDeleteKeyframe = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val trackNode = composeRule.onNodeWithTag("eep_day_timeline_track")
        val _ = trackNode.assertIsDisplayed()
        val trackBounds = trackNode.getUnclippedBoundsInRoot()

        val activeRects = view.systemGestureExclusionRects
        assertEquals(
            "Expected one systemGestureExclusion rect for eep_day_timeline_track",
            1,
            activeRects.size,
        )
        val activeRect = activeRects.single()
        val trackHeightPx = (trackBounds.bottom.value - trackBounds.top.value) * density
        val expectedHeightPx = min(trackHeightPx, 200f * density)
        val expectedCenterYPx = ((trackBounds.top.value + trackBounds.bottom.value) * 0.5f) * density
        val actualCenterYPx = (activeRect.top + activeRect.bottom) * 0.5f
        assertTrue(
            "EEP timeline exclusion height (${activeRect.height() / density}dp) must stay within 200dp cap",
            activeRect.height() / density <= 200.5f,
        )
        assertTrue(
            "EEP timeline exclusion height (${activeRect.height()}) should match capped height ($expectedHeightPx)",
            abs(activeRect.height() - expectedHeightPx) <= 2f,
        )
        assertTrue(
            "EEP timeline exclusion rect must stay vertically centered (actual=$actualCenterYPx, expected=$expectedCenterYPx)",
            abs(actualCenterYPx - expectedCenterYPx) <= 2f,
        )

        composeRule.runOnUiThread { showTimeline = false }
        composeRule.waitForIdle()
        assertTrue(
            "Dismissed EEP timeline must clear systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
            view.systemGestureExclusionRects.isEmpty(),
        )
    }

    private fun renderTimeline(
        width: Dp,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Surface {
                        Box(modifier = Modifier.width(width)) {
                            EepDayCycleTimelineCard(
                                draft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0),
                                isPlaying = false,
                                working = false,
                                envLockedByRlva = false,
                                onTogglePlay = {},
                                onScrub = {},
                                onSelectKeyframe = {},
                                onMoveKeyframe = { _, _ -> },
                                onAddKeyframe = {},
                                onLoadAssetToKeyframe = {},
                                onDeleteKeyframe = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }
}
