package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlacesHomeActionsBarPrivacyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeActionsBarRedactsRegionAndCoordinatesWhenHideLocationIsActiveAndRestoresWhenCleared() {
        var hideLocation by mutableStateOf(true)
        var teleportHomeClicked = false
        var setHomeClicked = false
        val positionFlow = MutableStateFlow<Vec3?>(Vec3(142.4f, 88.7f, 27.2f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PlacesHomeActionsBar(
                    currentRegion = RegionInfo(name = "Secret Cove", access = 13, handle = 42L),
                    agentPosition = positionFlow,
                    hideLocation = hideLocation,
                    canTeleportHome = true,
                    canSetHome = true,
                    onTeleportHome = { teleportHomeClicked = true },
                    onSetHome = { setHomeClicked = true },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_home_current_location")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Location Hidden", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("Secret Cove", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText("142", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()

        // Teleport Home and Set Home remain usable while location display is hidden.
        val _ = composeRule.onNodeWithTag("places_teleport_home_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        val _ = composeRule.onNodeWithTag("places_set_home_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue(teleportHomeClicked)
        assertTrue(setHomeClicked)

        // Lifting location hiding restores the region name and coordinates immediately.
        composeRule.runOnIdle {
            hideLocation = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_home_current_location")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Secret Cove (142, 88, 27)", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
    }
}
