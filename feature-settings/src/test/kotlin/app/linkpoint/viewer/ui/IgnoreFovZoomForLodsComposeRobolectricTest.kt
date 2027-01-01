package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ignoreFovZoomForLods
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IgnoreFovZoomForLodsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    @Test
    fun ignoreFovZoomForLodsSwitchRendersAndPersistsPreference() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("ignore_fov_zoom_for_lods_compose_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.forTier(DeviceTier.STANDARD))
        val host = ViewerHost(app, prefs)
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }

        assertFalse(host.ignoreFovZoomForLods.value)
        assertFalse(prefs.ignoreFovZoomForLods)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsMeshAvatarsTabSection(
                        host = host,
                        lodFactor = 2.0f,
                        deviceTier = DeviceTier.STANDARD,
                        runtimePolicy = runtimePolicy,
                        onOpenAvatarRenderSettings = {},
                    )
                }
            }
        }

        val toggle = composeRule.onNodeWithTag("settings_ignore_fov_zoom_for_lods_switch")
        val _ = toggle.performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
            .assertTextContains("Ignore FOV zoom for LODs", substring = true)
            .performClick()

        composeRule.waitForIdle()
        assertTrue(host.ignoreFovZoomForLods.value)
        assertTrue(prefs.ignoreFovZoomForLods)
        val _ = toggle.assertIsOn()
    }
}
