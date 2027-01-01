package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TerrainSculptBlockedBannerAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun blockedTerraformBannerExposesAssertiveLiveRegion() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TerrainSculptDockedPanel(
                    action = TerraformAction.RAISE,
                    brushSize = 1,
                    radiusMeters = 4f,
                    strengthFraction = 0.5f,
                    cameraMode = false,
                    sampleMode = false,
                    lockedHeightMeters = null,
                    canTerraform = false,
                    regionBlocksTerraform = true,
                    onSelectAction = {},
                    onSelectBrushSize = {},
                    onRadiusChange = {},
                    onStrengthChange = {},
                    onCameraModeChange = {},
                    onToggleSampleMode = {},
                    onClearLockedHeight = {},
                    onHaptic = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("terrain_sculpt_dock_blocked_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }
}
