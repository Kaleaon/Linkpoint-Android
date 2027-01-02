package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class WorldActionDeleteDrawerAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_world_action_delete_desc
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun resetResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun deleteConfirmDrawerExposesAssertiveBannerHeadingFocusTransferAndReachableActions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        val obj = SimObject(
            localId = 1001,
            fullId = UUID.fromString("44444444-5555-6666-7777-888888888888"),
        )
        var cancelled = false
        var permanentDeleteRequested = false

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        WorldActionInlineDeleteConfirmDrawer(
                            session = host.session,
                            worldActionRoot = obj,
                            displayName = "Test Crate",
                            rlvaAllowsEdit = true,
                            disconnectedMsg = "Disconnected.",
                            onStatus = {},
                            onCancel = { cancelled = true },
                            onRequestPermanentDelete = { permanentDeleteRequested = true },
                            onDismissSheet = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_delete_confirm_drawer")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

            val _ = composeRule.onNodeWithTag("world_delete_confirm_title", useUnmergedTree = true)
                .assertIsDisplayed()
                .assert(isHeading())
                .assertIsFocused()

            val _ = composeRule.onNodeWithTag("world_delete_move_to_trash")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("world_delete_permanently")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            assertTrue(permanentDeleteRequested)

            val _ = composeRule.onNodeWithTag("world_delete_cancel")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            assertTrue(cancelled)
        } finally {
            host.close()
        }
    }
}
