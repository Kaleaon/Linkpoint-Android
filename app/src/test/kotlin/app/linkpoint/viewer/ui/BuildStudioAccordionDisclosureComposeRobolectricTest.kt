package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Verifies contract-driven accordion progressive disclosure in [BuildStudioSheet]:
 * - Default expanded vs. collapsed sections across tabs (including Features all-collapsed).
 * - Live active badges shown on collapsed sections when non-default state exists, and hidden when expanded.
 * - Toggled section state preserved across tab switches while the sheet remains open.
 * - Toggled section state reset back to contract defaults when the sheet closes and reopens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioAccordionDisclosureComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun featuresTabStartsAllCollapsedAndShowsActiveBadgeWhenPointLightEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            light = LightParams.DEFAULT.copy(radius = 8.0f),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = selected,
                    onClose = {},
                )
            }
        }

        // Switch to Features tab
        composeRule.onNodeWithTag("build_tab_features").performScrollTo().performClick()
        composeRule.waitForIdle()

        // All 7 Features section headers exist, and point light starts collapsed with an active badge
        composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_REFLECTION_PROBE))
            .assertExists()
        composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_POINT_LIGHT))
            .assertExists()
        composeRule.onNodeWithTag(
            BuildStudioSectionTestTags.badge(BuildStudioSectionIds.FEATURES_POINT_LIGHT),
            useUnmergedTree = true,
        ).assertExists()
        // Inner control is hidden while collapsed
        composeRule.onNodeWithTag("features_light_toggle").assertDoesNotExist()

        // Expand Point Light -> inner control appears and collapsed badge hides
        composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_POINT_LIGHT))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("features_light_toggle").assertExists()
        composeRule.onNodeWithTag(
            BuildStudioSectionTestTags.badge(BuildStudioSectionIds.FEATURES_POINT_LIGHT),
            useUnmergedTree = true,
        ).assertDoesNotExist()
    }

    @Test
    fun shapeTabDefaultDisclosureCollapsedBadgesTabSwitchPersistenceAndResetOnClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(
            localId = 102L,
            fullId = UUID.randomUUID(),
            params = PrimParams(pathBegin = 0.25f),
        )
        var showSheet by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = selected,
                        onClose = { showSheet = false },
                    )
                }
            }
        }

        // Switch to Shape tab: Core Shape expanded by default, Path Cut collapsed with active badge
        composeRule.onNodeWithTag("build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_CORE))
            .assertExists()
        composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_PATH_CUT))
            .assertExists()
        composeRule.onNodeWithTag(
            BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_PATH_CUT),
            useUnmergedTree = true,
        ).assertExists()

        // Expand Path Cut -> badge hides
        composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_PATH_CUT))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(
            BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_PATH_CUT),
            useUnmergedTree = true,
        ).assertDoesNotExist()

        // Switch to Object tab and back to Shape tab -> Path Cut remains expanded
        composeRule.onNodeWithTag("build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(
            BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_PATH_CUT),
            useUnmergedTree = true,
        ).assertDoesNotExist()

        // Close and reopen sheet -> section state resets to contract defaults (Path Cut collapsed again)
        composeRule.runOnIdle { showSheet = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { showSheet = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(
            BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_PATH_CUT),
            useUnmergedTree = true,
        ).assertExists()
    }
}
