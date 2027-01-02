package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PersistentRadarMapPaneHeaderCaseRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun persistentRadarMapPaneHeaderTitleRespectsLayoutUppercaseHeaders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        var paneMode by mutableStateOf(PersistentSidePaneMode.BOTH)

        val pumpFrames: () -> Unit = {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
        }

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey(""),
                    layout = activeLayout,
                ) {
                    Box(modifier = Modifier.size(width = 680.dp, height = 560.dp)) {
                        PersistentRadarMapPane(
                            host = app.host,
                            paneMode = paneMode,
                            onCyclePaneMode = {},
                            onSelectPaneMode = { paneMode = it },
                        )
                    }
                }
            }
            pumpFrames()

            val headerTitle = composeRule.onNodeWithTag("persistent_pane_header_title", useUnmergedTree = true)
            val _ = headerTitle.assertIsDisplayed().assertTextEquals("Radar · Map")

            paneMode = PersistentSidePaneMode.RADAR
            pumpFrames()
            val _ = headerTitle.assertTextEquals("Radar")

            paneMode = PersistentSidePaneMode.MAP
            pumpFrames()
            val _ = headerTitle.assertTextEquals("Map")

            activeLayout = LayoutPacks.TERMINAL
            paneMode = PersistentSidePaneMode.BOTH
            pumpFrames()
            val _ = headerTitle.assertTextEquals("RADAR · MAP")

            paneMode = PersistentSidePaneMode.RADAR
            pumpFrames()
            val _ = headerTitle.assertTextEquals("RADAR")

            paneMode = PersistentSidePaneMode.MAP
            pumpFrames()
            val _ = headerTitle.assertTextEquals("MAP")
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }
}
