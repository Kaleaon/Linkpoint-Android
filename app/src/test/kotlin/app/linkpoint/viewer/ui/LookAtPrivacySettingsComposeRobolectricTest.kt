package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import app.linkpoint.viewer.world.shared.ProjectedPointAtBeam
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LookAtPrivacySettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun resetLookAtDefaults(app: TestLinkpointApp) {
        app.host.setHideLookAtFromOthers(false)
        app.host.setDontSendAnyLookAt(false)
        app.host.setShowLookAtCrosshairs(false)
        app.host.setShowLookAtNames(true)
        app.host.setHideOwnLookAtCrosshair(true)
        app.host.setShowLookAtLines(false)
        app.host.setShowSelectionBeam(true)
        app.host.setPrivatePointAtTarget(false)
    }

    @Test
    fun quickPrefsDrawerExposesLookAtTogglesAndPersistsAcrossRestart() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetLookAtDefaults(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickPrefsDrawer(
                    host = app.host,
                    onClose = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("quick_prefs_accordion_lookat_privacy").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_lookat_hide_others").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("quick_prefs_lookat_dont_send_any").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("quick_prefs_lookat_show_crosshairs").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("quick_prefs_lookat_show_names").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("quick_prefs_lookat_hide_own").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("quick_prefs_lookat_show_lines").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("quick_prefs_pointat_show_beam").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("quick_prefs_pointat_private").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.session.lookAtPrivacyPolicy.value.dontSendLookAtToOthers)
        assertTrue(app.host.session.lookAtPrivacyPolicy.value.dontSendAnyLookAt)
        assertTrue(app.host.session.privatePointAtTarget.value)

        // Verify persistence across a fresh Prefs instance (simulated restart)
        val reloaded = Prefs(app)
        assertTrue(reloaded.hideLookAtFromOthers)
        assertTrue(reloaded.dontSendAnyLookAt)
        assertTrue(reloaded.showLookAtCrosshairs)
        assertFalse(reloaded.showLookAtNames)
        assertFalse(reloaded.hideOwnLookAtCrosshair)
        assertTrue(reloaded.showLookAtLines)
        assertFalse(reloaded.showSelectionBeam)
        assertTrue(reloaded.privatePointAtTarget)
    }

    @Test
    fun settingsScreenSecurityPanelExposesLookAtTogglesAndPersists() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetLookAtDefaults(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SecurityBiometricSettingsPanel(
                        host = app.host,
                        accentColor = Color(0xFF57F1DB),
                        buttonShape = RoundedCornerShape(12.dp),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_lookat_hide_others_toggle").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("settings_lookat_dont_send_any_toggle").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("settings_lookat_show_crosshairs_toggle").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("settings_lookat_show_names_toggle").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("settings_lookat_hide_own_toggle").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("settings_lookat_show_lines_toggle").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("settings_pointat_show_beam_toggle").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("settings_pointat_private_toggle").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val reloaded = Prefs(app)
        assertTrue(reloaded.hideLookAtFromOthers)
        assertTrue(reloaded.dontSendAnyLookAt)
        assertTrue(reloaded.showLookAtCrosshairs)
        assertFalse(reloaded.showLookAtNames)
        assertFalse(reloaded.hideOwnLookAtCrosshair)
        assertTrue(reloaded.showLookAtLines)
        assertFalse(reloaded.showSelectionBeam)
        assertTrue(reloaded.privatePointAtTarget)
    }

    @Test
    fun projectedLookAtCrosshairOverlayDoesNotInterceptPointersOrAddTalkBackNodes() {
        val crosshairs = MutableStateFlow(
            listOf(
                ProjectedLookAtCrosshair(
                    sourceId = UUID.randomUUID(),
                    displayName = "Maya Lin",
                    colorArgb = 0xFF57F1DB.toInt(),
                    screenX = 180f,
                    screenY = 240f,
                    sourceScreenX = 80f,
                    sourceScreenY = 300f,
                    distanceMeters = 8f,
                ),
            ),
        )
        var clicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Button(
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("underlying_viewport_button"),
                    ) {
                        Text("Viewport")
                    }
                    ProjectedLookAtCrosshairOverlay(
                        crosshairsFlow = crosshairs,
                        visible = true,
                        allowAvatarNames = true,
                        showLines = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_lookat_crosshair_overlay").assertIsDisplayed()
        // Canvas overlay must not add duplicate TalkBack text nodes for resident names
        assertEquals(0, composeRule.onAllNodesWithText("Maya Lin").fetchSemanticsNodes().size)
        // Pointer events must pass through to underlying viewport controls
        val _ = composeRule.onNodeWithTag("underlying_viewport_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun projectedPointAtBeamOverlayDoesNotInterceptPointersOrAddTalkBackNodes() {
        val beams = MutableStateFlow(
            listOf(
                ProjectedPointAtBeam(
                    sourceId = UUID.randomUUID(),
                    targetId = UUID.randomUUID(),
                    colorArgb = 0xFF57F1DB.toInt(),
                    sourceScreenX = 120f,
                    sourceScreenY = 420f,
                    targetScreenX = 280f,
                    targetScreenY = 220f,
                    pointAtType = 1,
                    distanceMeters = 6f,
                    isSelf = true,
                ),
            ),
        )
        var clicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Button(
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("underlying_viewport_button"),
                    ) {
                        Text("Viewport")
                    }
                    ProjectedPointAtBeamOverlay(
                        beamsFlow = beams,
                        visible = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_pointat_beam_overlay").assertIsDisplayed()
        // Pointer events must pass through to underlying viewport controls
        val _ = composeRule.onNodeWithTag("underlying_viewport_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }
}
