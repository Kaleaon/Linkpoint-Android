package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioGridFrameBarComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun editAxisAtRootSwitchTogglesStateAndMeetsTouchTarget() {
        var latestSettings = BuildGridSettings()

        composeRule.setContent {
            var settings by remember { mutableStateOf(BuildGridSettings()) }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioGridFrameBar(
                    settings = settings,
                    referenceCandidates = emptyList(),
                    selectedReferenceLocalId = null,
                    enabled = true,
                    onSelectFrame = { frame ->
                        settings = settings.copy(frame = frame)
                        latestSettings = settings
                    },
                    onToggleSnap = { snap ->
                        settings = settings.copy(snapEnabled = snap)
                        latestSettings = settings
                    },
                    onToggleEditAxisAtRoot = { editAxisAtRoot ->
                        settings = settings.copy(editAxisAtRoot = editAxisAtRoot)
                        latestSettings = settings
                    },
                    onSelectReferenceLocalId = {},
                    onOpenGridOptions = {},
                )
            }
        }

        assertFalse(latestSettings.editAxisAtRoot)

        val _ = composeRule.onNodeWithTag("build_grid_edit_axis_at_root")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Edit axis at root", substring = true)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(latestSettings.editAxisAtRoot)

        val _ = composeRule.onNodeWithTag("build_grid_edit_axis_at_root").performClick()
        composeRule.waitForIdle()
        assertFalse(latestSettings.editAxisAtRoot)
    }

    @Test
    fun editAxisAtRootSwitchIsDisabledWhenLocked() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioGridFrameBar(
                    settings = BuildGridSettings(editAxisAtRoot = true),
                    referenceCandidates = emptyList(),
                    selectedReferenceLocalId = null,
                    enabled = false,
                    onSelectFrame = {},
                    onToggleSnap = {},
                    onToggleEditAxisAtRoot = {},
                    onSelectReferenceLocalId = {},
                    onOpenGridOptions = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("build_grid_edit_axis_at_root")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertHeightIsAtLeast(48.dp)
    }
}
