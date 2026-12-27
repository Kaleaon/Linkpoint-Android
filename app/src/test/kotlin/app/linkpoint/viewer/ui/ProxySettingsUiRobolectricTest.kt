package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5AuthMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadProxyConfig
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProxySettingsUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loginTopBarProxyShortcutOpensSheetAndMeetsTouchTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.defaultPalette()) {
                    LoginTopBar(
                        host = host,
                        maxWidth = 600.dp,
                        wrapTopBar = false,
                        paletteKey = Palettes.defaultPalette().key,
                        layoutKey = "default",
                        appLanguageTag = "",
                        onOpenLanguagePicker = {},
                        onOpenSound = {},
                        onOpenAppearance = {},
                        onOpenSettings = {},
                    )
                }
            }

            composeRule.onNodeWithTag("login_proxy_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()

            composeRule.onNodeWithTag("proxy_settings_sheet").assertIsDisplayed()
            composeRule.onNodeWithTag("proxy_socks5_card").assertIsDisplayed()
            composeRule.onNodeWithTag("proxy_http_card").assertIsDisplayed()
        } finally {
            host.close()
        }
    }

    @Test
    fun connectionSettingsPanelProxyRowOpensSheetAndSavesConfig() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            host.updateProxyConfig(ProxyConfig.DIRECT)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.defaultPalette()) {
                    ConnectionSettingsPanel(
                        host = host,
                        prefs = host.prefs,
                        onOpenCacheManager = {},
                    )
                }
            }

            composeRule.onNodeWithTag("settings_proxy_row")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()

            composeRule.onNodeWithTag("proxy_settings_sheet").assertIsDisplayed()

            // Enable SOCKS5 proxy and configure host, port, and Username & Password auth.
            composeRule.onNodeWithTag("proxy_socks5_toggle").performClick()
            composeRule.onNodeWithTag("proxy_socks5_host_input").performTextInput("127.0.0.1")
            composeRule.onNodeWithTag("proxy_socks5_port_input").performTextClearance()
            composeRule.onNodeWithTag("proxy_socks5_port_input").performTextInput("1085")
            composeRule.onNodeWithTag("proxy_socks5_auth_user_pass").performScrollTo().performClick()
            composeRule.onNodeWithTag("proxy_keystore_note").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("proxy_socks5_username_input").performScrollTo().performTextInput("alice")
            composeRule.onNodeWithTag("proxy_socks5_password_input").performScrollTo().performTextInput("top-secret")

            // Enable HTTP proxy and configure host/port.
            composeRule.onNodeWithTag("proxy_http_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag("proxy_http_host_input").performScrollTo().performTextInput("proxy.example.net")
            composeRule.onNodeWithTag("proxy_http_port_input").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("proxy_http_port_input").performTextInput("8080")

            // Select Other HTTP Traffic -> Use SOCKS5 Proxy.
            composeRule.onNodeWithTag("proxy_other_http_socks5").performScrollTo().performClick()

            // Save & Apply.
            composeRule.onNodeWithTag("proxy_save_button").performClick()
            composeRule.waitForIdle()

            val active = host.proxyConfig.value
            assertTrue(active.socks5Enabled)
            assertEquals("127.0.0.1", active.socks5Host)
            assertEquals(1085, active.socks5Port)
            assertEquals(Socks5AuthMode.USERNAME_PASSWORD, active.socks5AuthMode)
            assertEquals("alice", active.socks5Username)
            assertEquals("top-secret", active.socks5Password)
            assertTrue(active.httpEnabled)
            assertEquals("proxy.example.net", active.httpHost)
            assertEquals(8080, active.httpPort)
            assertEquals(OtherHttpProxyMode.USE_SOCKS5_PROXY, active.otherHttpMode)

            // Confirm persistence round-trip via Prefs.
            val reloaded = Prefs(app).loadProxyConfig()
            assertEquals(active, reloaded)
        } finally {
            host.updateProxyConfig(ProxyConfig.DIRECT)
            host.close()
        }
    }

    @Test
    fun proxySettingsSheetShowsValidationBannerOnInvalidPort() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            host.updateProxyConfig(ProxyConfig.DIRECT)
            var dismissed = false

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.defaultPalette()) {
                    ProxySettingsSheet(
                        host = host,
                        onDismiss = { dismissed = true },
                    )
                }
            }

            composeRule.onNodeWithTag("proxy_http_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag("proxy_http_host_input").performScrollTo().performTextInput("proxy.example.net")
            composeRule.onNodeWithTag("proxy_http_port_input").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("proxy_http_port_input").performTextInput("70000")

            composeRule.onNodeWithTag("proxy_save_button").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("proxy_status_banner").performScrollTo().assertIsDisplayed()
            assertEquals(ProxyConfig.DIRECT, host.proxyConfig.value)
            assertEquals(false, dismissed)
        } finally {
            host.close()
        }
    }
}
