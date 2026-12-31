package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * End-to-end Compose Robolectric coverage verifying [Main] launches the 3D World on split-capable
 * tablets with the split cockpit collapsed by default (`DEFAULT_WORLD_SPLIT_COCKPIT_ENABLED = false`),
 * expands in one tap via `split_cockpit_expand`, collapses back via `split_cockpit_collapse`,
 * preserves independent non-World `sidePaneVisible` state, and honors deep links with
 * `enableSplitCockpit = true`.
 */
@RunWith(RobolectricTestRunner::class)
class WorldSplitCockpitDefaultCollapsedComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @After
    fun tearDown() {
        val host = testHost()
        host.imTarget.value = null
        host.setDesktopFloatersEnabled(false)
    }

    private fun mountMainInWorld(posture: WindowPostureState = WindowPostureState.FLAT) {
        val host = testHost()
        host.imTarget.value = null
        host.setDesktopFloatersEnabled(false)
        val _ = host.requestAppNavigation(tab = "WORLD")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wideHorizontalTabletWorldStartsCollapsedExpandsOnTapAndCollapsesBack() {
        mountMainInWorld()

        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("split_cockpit_expand")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("split_cockpit_collapse").assertDoesNotExist()

        // Tapping split_cockpit_expand opens the docked cockpit with >= 48dp collapse control.
        val _ = composeRule.onNodeWithTag("split_cockpit_expand").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("split_cockpit_collapse")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("split_cockpit_expand").assertDoesNotExist()

        // Tapping split_cockpit_collapse returns to the full-viewport World with expand chip.
        val _ = composeRule.onNodeWithTag("split_cockpit_collapse").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("split_cockpit_expand").assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portraitStackedTabletWorldStartsCollapsedAndExpandsOnTap() {
        mountMainInWorld()

        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("split_cockpit_expand")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("split_cockpit_expand").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("split_cockpit_collapse").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun deepLinkInWorldOpensSplitCockpitImmediatelyFromCollapsedDefault() {
        val host = testHost()
        mountMainInWorld()

        val _ = composeRule.onNodeWithTag("split_cockpit_expand").assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()

        composeRule.runOnUiThread {
            host.imTarget.value = UUID.randomUUID() to "Deep Link Resident"
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("split_cockpit_collapse").assertIsDisplayed()
        composeRule.onNodeWithTag("split_cockpit_expand").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun expandingWorldSplitCockpitKeepsNonWorldSidePaneIndependent() {
        val host = testHost()
        mountMainInWorld()

        // Expand World split cockpit.
        val _ = composeRule.onNodeWithTag("split_cockpit_expand").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertIsDisplayed()

        // Switching to Chat must keep non-World sidePaneVisible collapsed (independent state).
        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(tab = "CHAT")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("non_world_split_secondary_pane").assertDoesNotExist()

        // Returning to World preserves the expanded splitCockpitEnabled state.
        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(tab = "WORLD")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertIsDisplayed()
    }
}
