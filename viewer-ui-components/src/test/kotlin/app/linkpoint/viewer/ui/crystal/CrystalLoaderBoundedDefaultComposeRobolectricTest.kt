package app.linkpoint.viewer.ui.crystal

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.uicomponents.TestViewerUiComponentsApp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CrystalLoaderBoundedDefaultComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun defaultBoundedAllowsWaitForIdleWithoutDisablingMainClockAutoAdvance() {
        assertTrue(
            "TestViewerUiComponentsApp should enable bounded CrystalLoader animations by default",
            CrystalLoaderDefaults.defaultBounded,
        )
        assertTrue(composeRule.mainClock.autoAdvance)

        var observedLocalBounded = false
        composeRule.setContent {
            MaterialTheme {
                observedLocalBounded = LocalCrystalLoaderBounded.current
                Column {
                    CrystalLoader(
                        modifier = Modifier.testTag("crystal_loader_inline"),
                        variant = CrystalLoaderVariant.Inline,
                    )
                    CrystalLoader(
                        modifier = Modifier.testTag("crystal_loader_block"),
                        variant = CrystalLoaderVariant.Block,
                    )
                    LinkpointLoadingState(
                        modifier = Modifier.testTag("loading_state_inline"),
                        layout = LinkpointLoadingLayout.Inline,
                        label = "Loading inline…",
                    )
                    LinkpointLoadingState(
                        modifier = Modifier.testTag("loading_state_block"),
                        layout = LinkpointLoadingLayout.Block,
                        label = "Loading block…",
                    )
                }
            }
        }

        // Completes without disabling mainClock.autoAdvance because TestViewerUiComponentsApp sets defaultBounded = true.
        composeRule.waitForIdle()
        assertTrue(observedLocalBounded)
        val _ = composeRule.onNodeWithTag("crystal_loader_inline").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("crystal_loader_block").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("loading_state_inline").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("loading_state_block").assertIsDisplayed()
    }

    @Test
    fun explicitLocalCrystalLoaderBoundedFalseOptOutOverridesTestDefault() {
        composeRule.mainClock.autoAdvance = false
        var observedLocalBounded = true

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalCrystalLoaderBounded provides false) {
                    observedLocalBounded = LocalCrystalLoaderBounded.current
                    Column {
                        CrystalLoader(
                            modifier = Modifier.testTag("crystal_loader_unbounded"),
                            variant = CrystalLoaderVariant.Block,
                        )
                        LinkpointLoadingState(
                            modifier = Modifier.testTag("loading_state_unbounded"),
                            layout = LinkpointLoadingLayout.Inline,
                            label = "Continuous loading…",
                        )
                    }
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        assertFalse(observedLocalBounded)
        val _ = composeRule.onNodeWithTag("crystal_loader_unbounded").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("loading_state_unbounded").assertIsDisplayed()

        // Advance past a full bounded cycle to confirm continuous unbounded rendering stays active without error.
        composeRule.mainClock.advanceTimeBy(CrystalLoaderDefaults.BOUNDED_DURATION_MS + 500L)
        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("crystal_loader_unbounded").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("loading_state_unbounded").assertIsDisplayed()
    }
}
