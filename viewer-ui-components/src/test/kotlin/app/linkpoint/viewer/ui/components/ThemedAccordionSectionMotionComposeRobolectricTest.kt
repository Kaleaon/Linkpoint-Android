package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedAccordionSectionMotionComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun captureChevronPixels(view: View): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val chevronRect = composeRule
            .onNodeWithTag("themed_accordion_chevron", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        val left = chevronRect.left.roundToInt().coerceIn(0, bitmap.width - 1)
        val top = chevronRect.top.roundToInt().coerceIn(0, bitmap.height - 1)
        val right = chevronRect.right.roundToInt().coerceIn(left + 1, bitmap.width)
        val bottom = chevronRect.bottom.roundToInt().coerceIn(top + 1, bitmap.height)
        val width = right - left
        val height = bottom - top
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, left, top, width, height)
        return pixels
    }

    @Test
    fun expressiveProfileAnimatesBodyAndChevronDisposesBodyAndAvoidsCollapsedGap() {
        var expanded by mutableStateOf(false)
        var bodyComposedCount = 0
        var bodyDisposedCount = 0
        var resolvedLook: ResolvedLook? = null
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                resolvedLook = LocalLinkpointLook.current
                val motion = MotionResolver.resolve(
                    motionProfile = MotionProfile.EXPRESSIVE,
                    reducedMotion = false,
                    powerOrThermalSuspended = false,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides false,
                    LocalLinkpointMotion provides motion,
                ) {
                    Surface {
                        ThemedAccordionSection(
                            title = "Environment & Sky",
                            expanded = expanded,
                            onToggle = { expanded = !expanded },
                            containerModifier = Modifier
                                .width(320.dp)
                                .testTag("motion_accordion_container"),
                            modifier = Modifier.testTag("motion_accordion_header"),
                        ) {
                            DisposableEffect(Unit) {
                                bodyComposedCount += 1
                                onDispose {
                                    bodyDisposedCount += 1
                                }
                            }
                            Text(
                                text = "Volumetric Clouds",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("motion_accordion_body"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        val view = requireNotNull(rootView)
        assertTrue(
            "Expected M3_EXPRESSIVE cardStackSpacing > 0.dp to verify collapsed gap elimination",
            look.cardStackSpacing > 0.dp,
        )

        // Initial collapsed state: body absent, no trailing cardStackSpacing gap.
        composeRule.onNodeWithTag("motion_accordion_body").assertDoesNotExist()
        val collapsedHeaderBounds = composeRule.onNodeWithTag("motion_accordion_header").getUnclippedBoundsInRoot()
        val collapsedContainerBounds = composeRule.onNodeWithTag("motion_accordion_container").getUnclippedBoundsInRoot()
        assertEquals(
            "Collapsed accordion container must not include trailing cardStackSpacing gap",
            collapsedHeaderBounds.height.value,
            collapsedContainerBounds.height.value,
            1f,
        )
        val collapsedChevronPixels = captureChevronPixels(view)

        // Expand with manual clock: body enters and chevron reaches intermediate rotation before settling.
        composeRule.mainClock.autoAdvance = false
        expanded = true
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(32L)
        composeRule.onNodeWithTag("motion_accordion_body").assertExists()
        val midExpandChevronPixels = captureChevronPixels(view)

        // Settle expansion: body displayed at cardStackSpacing below header, chevron rotated 180deg.
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("motion_accordion_body").assertIsDisplayed()
        assertEquals("Body should compose once when expanded", 1, bodyComposedCount)
        assertEquals("Body should not be disposed while expanded", 0, bodyDisposedCount)

        val expandedHeaderBounds = composeRule.onNodeWithTag("motion_accordion_header").getUnclippedBoundsInRoot()
        val expandedBodyBounds = composeRule.onNodeWithTag("motion_accordion_body").getUnclippedBoundsInRoot()
        assertEquals(
            "Expanded body must sit cardStackSpacing below header",
            look.cardStackSpacing.value,
            (expandedBodyBounds.top - expandedHeaderBounds.bottom).value,
            1.5f,
        )
        val expandedChevronPixels = captureChevronPixels(view)
        assertFalse(
            "Expanded chevron (180deg) must differ visually from collapsed chevron (0deg)",
            collapsedChevronPixels.contentEquals(expandedChevronPixels),
        )
        assertFalse(
            "EXPRESSIVE chevron must pass through an intermediate rotation frame rather than snapping",
            midExpandChevronPixels.contentEquals(collapsedChevronPixels) ||
                midExpandChevronPixels.contentEquals(expandedChevronPixels),
        )

        // Collapse with manual clock: body remains present during shrink exit rather than snapping off on frame 1.
        composeRule.mainClock.autoAdvance = false
        expanded = false
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(16L)
        composeRule.onNodeWithTag("motion_accordion_body").assertExists()
        assertEquals("Body must remain composed while exit transition is running", 0, bodyDisposedCount)

        // Settle collapse: body disposed, chevron back to 0deg, no trailing spacing gap.
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("motion_accordion_body").assertDoesNotExist()
        assertEquals("Body must be disposed after collapse settles", 1, bodyDisposedCount)

        val recollapsedHeaderBounds = composeRule.onNodeWithTag("motion_accordion_header").getUnclippedBoundsInRoot()
        val recollapsedContainerBounds = composeRule.onNodeWithTag("motion_accordion_container").getUnclippedBoundsInRoot()
        assertEquals(
            "Recollapsed accordion container must not leave trailing cardStackSpacing gap",
            recollapsedHeaderBounds.height.value,
            recollapsedContainerBounds.height.value,
            1f,
        )
        val recollapsedChevronPixels = captureChevronPixels(view)
        assertTrue(
            "Recollapsed chevron must return to 0deg orientation",
            collapsedChevronPixels.contentEquals(recollapsedChevronPixels),
        )
    }

    @Test
    fun standardProfileAnimatesExitAndDisposesBodyOnSettlement() {
        var expanded by mutableStateOf(true)
        var bodyDisposedCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.DEFAULT,
            ) {
                val motion = MotionResolver.resolve(
                    motionProfile = MotionProfile.STANDARD,
                    reducedMotion = false,
                    powerOrThermalSuspended = false,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides false,
                    LocalLinkpointMotion provides motion,
                ) {
                    Surface {
                        ThemedAccordionSection(
                            title = "Audio Channels",
                            expanded = expanded,
                            onToggle = { expanded = !expanded },
                            containerModifier = Modifier
                                .width(320.dp)
                                .testTag("std_accordion_container"),
                            modifier = Modifier.testTag("std_accordion_header"),
                        ) {
                            DisposableEffect(Unit) {
                                onDispose {
                                    bodyDisposedCount += 1
                                }
                            }
                            Text(
                                text = "Master Volume",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .testTag("std_accordion_body"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("std_accordion_body").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = false
        expanded = false
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(16L)
        composeRule.onNodeWithTag("std_accordion_body").assertExists()
        assertEquals(0, bodyDisposedCount)

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("std_accordion_body").assertDoesNotExist()
        assertEquals(1, bodyDisposedCount)

        val headerBounds = composeRule.onNodeWithTag("std_accordion_header").getUnclippedBoundsInRoot()
        val containerBounds = composeRule.onNodeWithTag("std_accordion_container").getUnclippedBoundsInRoot()
        assertEquals(headerBounds.height.value, containerBounds.height.value, 1f)
    }

    @Test
    fun reducedMotionAndPowerSuspensionSnapImmediatelyWithoutAnimationFrames() {
        var expanded by mutableStateOf(false)
        var reduceMotion by mutableStateOf(true)
        var powerSuspended by mutableStateOf(false)
        var bodyDisposedCount = 0
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val motion = MotionResolver.resolve(
                    motionProfile = MotionProfile.EXPRESSIVE,
                    reducedMotion = false,
                    powerOrThermalSuspended = powerSuspended,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                    LocalLinkpointMotion provides motion,
                ) {
                    Surface {
                        ThemedAccordionSection(
                            title = "Accessibility Motion",
                            expanded = expanded,
                            onToggle = { expanded = !expanded },
                            containerModifier = Modifier
                                .width(320.dp)
                                .testTag("reduced_accordion_container"),
                            modifier = Modifier.testTag("reduced_accordion_header"),
                        ) {
                            DisposableEffect(Unit) {
                                onDispose {
                                    bodyDisposedCount += 1
                                }
                            }
                            Text(
                                text = "Reduced Motion Body",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("reduced_accordion_body"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val view = requireNotNull(rootView)
        val collapsedChevron = captureChevronPixels(view)

        // 1. In-app reduced motion (via LocalReduceMotionPreference): expands & collapses in 1 frame.
        composeRule.mainClock.autoAdvance = false
        expanded = true
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("reduced_accordion_body").assertIsDisplayed()
        val snappedExpandedChevron = captureChevronPixels(view)
        assertFalse(
            "Reduced motion expand must snap chevron to 180deg on frame 1",
            collapsedChevron.contentEquals(snappedExpandedChevron),
        )

        expanded = false
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(1L)
        composeRule.onNodeWithTag("reduced_accordion_body").assertDoesNotExist()
        assertEquals("Reduced motion collapse must dispose body immediately", 1, bodyDisposedCount)
        assertTrue(
            "Reduced motion collapse must snap chevron back to 0deg immediately",
            collapsedChevron.contentEquals(captureChevronPixels(view)),
        )
        val reducedHeaderBounds = composeRule.onNodeWithTag("reduced_accordion_header").getUnclippedBoundsInRoot()
        val reducedContainerBounds = composeRule.onNodeWithTag("reduced_accordion_container").getUnclippedBoundsInRoot()
        assertEquals(reducedHeaderBounds.height.value, reducedContainerBounds.height.value, 1f)

        // 2. Power/thermal suspension (via MotionResolver isMotionCollapsed): also snaps immediately.
        reduceMotion = false
        powerSuspended = true
        expanded = true
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("reduced_accordion_body").assertIsDisplayed()
        assertTrue(
            "Power-suspended expand must snap chevron to 180deg immediately",
            snappedExpandedChevron.contentEquals(captureChevronPixels(view)),
        )

        expanded = false
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(1L)
        composeRule.onNodeWithTag("reduced_accordion_body").assertDoesNotExist()
        assertEquals("Power-suspended collapse must dispose body immediately", 2, bodyDisposedCount)
        assertTrue(
            "Power-suspended collapse must snap chevron back to 0deg immediately",
            collapsedChevron.contentEquals(captureChevronPixels(view)),
        )
        composeRule.mainClock.autoAdvance = true
    }

    @Test
    fun talkBackHeadingRoleAndStateSemanticsPreservedAcrossMotionStates() {
        var expanded by mutableStateOf(false)
        var profile by mutableStateOf(MotionProfile.EXPRESSIVE)
        var reduceMotion by mutableStateOf(false)
        var powerSuspended by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val motion = MotionResolver.resolve(
                    motionProfile = profile,
                    reducedMotion = reduceMotion,
                    powerOrThermalSuspended = powerSuspended,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                    LocalLinkpointMotion provides motion,
                ) {
                    ThemedAccordionSection(
                        title = "Graphics Settings",
                        expanded = expanded,
                        onToggle = { expanded = !expanded },
                        modifier = Modifier.testTag("a11y_motion_header"),
                    ) {
                        Text("Shadow Quality", modifier = Modifier.testTag("a11y_motion_body"))
                    }
                }
            }
        }

        val matrix = listOf(
            Triple(MotionProfile.EXPRESSIVE, false, false),
            Triple(MotionProfile.STANDARD, false, false),
            Triple(MotionProfile.EXPRESSIVE, true, false),
            Triple(MotionProfile.EXPRESSIVE, false, true),
        )

        for ((nextProfile, nextReduced, nextSuspended) in matrix) {
            composeRule.runOnUiThread {
                profile = nextProfile
                reduceMotion = nextReduced
                powerSuspended = nextSuspended
                expanded = false
            }
            composeRule.waitForIdle()

            val header = composeRule.onNodeWithTag("a11y_motion_header")
            header.assertIsDisplayed()
            header.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            header.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
            composeRule.onNodeWithTag("a11y_motion_body").assertDoesNotExist()

            composeRule.runOnUiThread { expanded = true }
            composeRule.waitForIdle()

            header.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            header.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            header.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
            composeRule.onNodeWithTag("a11y_motion_body").assertIsDisplayed()
        }
    }
}
