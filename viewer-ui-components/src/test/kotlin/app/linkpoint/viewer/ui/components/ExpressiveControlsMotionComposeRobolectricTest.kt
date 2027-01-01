package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpressiveControlsMotionComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun m3ExpressiveCheckboxAnimatesWhenActiveAndSnapsWhenCollapsed() {
        var checked by mutableStateOf(true)
        var activeMotionProfile by mutableStateOf(MotionProfile.EXPRESSIVE)
        var reduceMotion by mutableStateOf(false)
        var powerSuspended by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val motion = MotionResolver.resolve(
                    motionProfile = activeMotionProfile,
                    reducedMotion = reduceMotion,
                    powerOrThermalSuspended = powerSuspended,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                    LocalLinkpointMotion provides motion,
                ) {
                    SkinCheckboxIndicator(
                        checked = checked,
                        enabled = true,
                    )
                }
            }
        }

        // Active EXPRESSIVE profile: unchecking animates out over pressSpec() rather than snapping on frame 1.
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_checkbox_m3_expressive").assertIsDisplayed()
        composeRule.onNodeWithTag("skin_checkbox_m3_expressive_check").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = false
        checked = false
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(16L)
        composeRule.onNodeWithTag("skin_checkbox_m3_expressive_check").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_checkbox_m3_expressive_check").assertDoesNotExist()

        // Collapsed via reducedMotion: unchecking snaps off immediately on the first frame.
        checked = true
        reduceMotion = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_checkbox_m3_expressive_check").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = false
        checked = false
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("skin_checkbox_m3_expressive_check").assertDoesNotExist()

        // Collapsed via power/thermal suspension: checking snaps on immediately.
        reduceMotion = false
        powerSuspended = true
        checked = true
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("skin_checkbox_m3_expressive_check").assertIsDisplayed()
        composeRule.mainClock.autoAdvance = true

        // STANDARD profile toggles cleanly.
        powerSuspended = false
        activeMotionProfile = MotionProfile.STANDARD
        checked = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_checkbox_m3_expressive_check").assertDoesNotExist()
    }

    @Test
    fun m3ExpressiveRadioAnimatesWhenActiveAndSnapsWhenCollapsed() {
        var selected by mutableStateOf(true)
        var activeMotionProfile by mutableStateOf(MotionProfile.EXPRESSIVE)
        var reduceMotion by mutableStateOf(false)
        var powerSuspended by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val motion = MotionResolver.resolve(
                    motionProfile = activeMotionProfile,
                    reducedMotion = reduceMotion,
                    powerOrThermalSuspended = powerSuspended,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                    LocalLinkpointMotion provides motion,
                ) {
                    SkinRadioIndicator(
                        selected = selected,
                        enabled = true,
                    )
                }
            }
        }

        // Active EXPRESSIVE profile: deselecting animates dot scale down rather than snapping immediately.
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_radio_m3_expressive").assertIsDisplayed()
        composeRule.onNodeWithTag("skin_radio_m3_expressive_dot").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = false
        selected = false
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(16L)
        composeRule.onNodeWithTag("skin_radio_m3_expressive_dot").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_radio_m3_expressive_dot").assertDoesNotExist()

        // Collapsed via reducedMotion: deselecting snaps off immediately on the first frame.
        selected = true
        reduceMotion = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_radio_m3_expressive_dot").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = false
        selected = false
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("skin_radio_m3_expressive_dot").assertDoesNotExist()

        // Collapsed via power/thermal suspension: selecting snaps on immediately.
        reduceMotion = false
        powerSuspended = true
        selected = true
        Snapshot.sendApplyNotifications()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("skin_radio_m3_expressive_dot").assertIsDisplayed()
        composeRule.mainClock.autoAdvance = true

        // STANDARD profile toggles cleanly.
        powerSuspended = false
        activeMotionProfile = MotionProfile.STANDARD
        selected = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_radio_m3_expressive_dot").assertDoesNotExist()
    }

    @Test
    fun segStyleFillSelectorConsumesMotionAcrossProfilesAndCollapsedStates() {
        var selected by mutableStateOf("alpha")
        var activeMotionProfile by mutableStateOf(MotionProfile.EXPRESSIVE)
        var reduceMotion by mutableStateOf(false)
        var powerSuspended by mutableStateOf(false)

        val options = listOf(
            ThemedSegmentedOption(value = "alpha", label = "Alpha", testTag = "seg_opt_alpha"),
            ThemedSegmentedOption(value = "beta", label = "Beta", testTag = "seg_opt_beta"),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val motion = MotionResolver.resolve(
                    motionProfile = activeMotionProfile,
                    reducedMotion = reduceMotion,
                    powerOrThermalSuspended = powerSuspended,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                    LocalLinkpointMotion provides motion,
                ) {
                    ThemedSegmentedSelector(
                        options = options,
                        selectedValue = selected,
                        onSelect = { selected = it },
                    )
                }
            }
        }

        val motionMatrix = listOf(
            Triple(MotionProfile.EXPRESSIVE, false, false),
            Triple(MotionProfile.STANDARD, false, false),
            Triple(MotionProfile.EXPRESSIVE, true, false),
            Triple(MotionProfile.EXPRESSIVE, false, true),
        )

        for ((profile, reduced, suspended) in motionMatrix) {
            activeMotionProfile = profile
            reduceMotion = reduced
            powerSuspended = suspended
            selected = "alpha"
            composeRule.waitForIdle()

            val alphaNode = composeRule.onNodeWithTag("seg_opt_alpha")
            val betaNode = composeRule.onNodeWithTag("seg_opt_beta")
            alphaNode.assertIsDisplayed().assertIsSelected()
            betaNode.assertIsDisplayed().assertIsNotSelected()

            val bounds = betaNode.getUnclippedBoundsInRoot()
            assertTrue("Segment width ${bounds.width} < 48.dp", bounds.width >= 48.dp)
            assertTrue("Segment height ${bounds.height} < 48.dp", bounds.height >= 48.dp)

            betaNode.performClick()
            composeRule.waitForIdle()
            assertEquals("beta", selected)
            betaNode.assertIsSelected()
            alphaNode.assertIsNotSelected()
        }
    }

    @Test
    fun themedDialogConsumesOverlayMotionAcrossProfilesAndCollapsedStates() {
        var showDialog by mutableStateOf(true)
        var activeMotionProfile by mutableStateOf(MotionProfile.EXPRESSIVE)
        var reduceMotion by mutableStateOf(false)
        var powerSuspended by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val motion = MotionResolver.resolve(
                    motionProfile = activeMotionProfile,
                    reducedMotion = reduceMotion,
                    powerOrThermalSuspended = powerSuspended,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                    LocalLinkpointMotion provides motion,
                ) {
                    if (showDialog) {
                        ThemedDialog(
                            title = "Expressive Dialog",
                            onDismissRequest = { showDialog = false },
                            playTransitionSound = false,
                        ) {
                            Text("Dialog Body", modifier = Modifier.testTag("expressive_dialog_body"))
                        }
                    }
                }
            }
        }

        val motionMatrix = listOf(
            Triple(MotionProfile.EXPRESSIVE, false, false),
            Triple(MotionProfile.STANDARD, false, false),
            Triple(MotionProfile.EXPRESSIVE, true, false),
            Triple(MotionProfile.EXPRESSIVE, false, true),
        )

        for ((profile, reduced, suspended) in motionMatrix) {
            showDialog = false
            composeRule.waitForIdle()

            activeMotionProfile = profile
            reduceMotion = reduced
            powerSuspended = suspended
            showDialog = true
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Expressive Dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("expressive_dialog_body").assertIsDisplayed()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetConsumesOverlayAndSettleMotionAcrossProfilesAndCollapsedStates() {
        var showSheet by mutableStateOf(true)
        var activeMotionProfile by mutableStateOf(MotionProfile.EXPRESSIVE)
        var reduceMotion by mutableStateOf(false)
        var powerSuspended by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val motion = MotionResolver.resolve(
                    motionProfile = activeMotionProfile,
                    reducedMotion = reduceMotion,
                    powerOrThermalSuspended = powerSuspended,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                    LocalLinkpointMotion provides motion,
                ) {
                    if (showSheet) {
                        ThemedBottomSheet(
                            onDismissRequest = { showSheet = false },
                            title = "Expressive Sheet",
                            playTransitionSound = false,
                        ) {
                            Text("Sheet Body", modifier = Modifier.testTag("expressive_sheet_body"))
                        }
                    }
                }
            }
        }

        val motionMatrix = listOf(
            Triple(MotionProfile.EXPRESSIVE, false, false),
            Triple(MotionProfile.STANDARD, false, false),
            Triple(MotionProfile.EXPRESSIVE, true, false),
            Triple(MotionProfile.EXPRESSIVE, false, true),
        )

        for ((profile, reduced, suspended) in motionMatrix) {
            showSheet = false
            composeRule.waitForIdle()

            activeMotionProfile = profile
            reduceMotion = reduced
            powerSuspended = suspended
            showSheet = true
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Expressive Sheet").assertIsDisplayed()
            composeRule.onNodeWithTag("expressive_sheet_body").assertIsDisplayed()
        }
    }
}
