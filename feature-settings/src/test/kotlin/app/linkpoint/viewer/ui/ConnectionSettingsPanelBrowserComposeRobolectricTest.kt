package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.PreferredBrowserBehavior
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
class ConnectionSettingsPanelBrowserComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun webBrowserChipsUpdateViewerHostStateAndPersistToPrefs() {
        val previousLocale = Locale.getDefault()
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.settings_connection_web_browser_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        val sp = app.getSharedPreferences("connection_web_browser_ui_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        try {
            Locale.setDefault(Locale.US)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ConnectionSettingsPanel(
                            host = host,
                            presetGroup = PaletteFamily.entries.first(),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Default selection is In-app (all links)
            val _ = composeRule.onNodeWithTag("settings_web_browser_in_app_all")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsSelected()
            assertEquals(PreferredBrowserBehavior.IN_APP_ALL, host.preferredBrowserBehavior.value)

            // Selecting In-app (SL links) updates state & prefs
            val _ = composeRule.onNodeWithTag("settings_web_browser_in_app_sl_only")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_web_browser_in_app_sl_only").assertIsSelected()
            assertEquals(PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY, host.preferredBrowserBehavior.value)
            assertEquals(PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY, host.prefs.preferredBrowserBehavior)

            // Selecting External browser updates state & prefs
            val _ = composeRule.onNodeWithTag("settings_web_browser_system")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_web_browser_system").assertIsSelected()
            assertEquals(PreferredBrowserBehavior.SYSTEM_BROWSER, host.preferredBrowserBehavior.value)
            assertEquals(PreferredBrowserBehavior.SYSTEM_BROWSER, host.prefs.preferredBrowserBehavior)
        } finally {
            host.close()
            Locale.setDefault(previousLocale)
        }
    }
}
