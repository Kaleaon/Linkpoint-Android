package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5AuthMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadProxyConfig
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProxySettingsUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loginTopBarProxyShortcutOpensSheetAndMeetsTouchTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LoginTopBar(
                        host = host,
                        maxWidth = 600.dp,
                        wrapTopBar = false,
                        paletteKey = Palettes.ALL.first().key,
                        layoutKey = "default",
                        appLanguageTag = "",
                        onOpenLanguagePicker = {},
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
            host.updateProxyConfig(ProxyConfig.DISABLED)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ProxyAndHandoffSettingsPanel(
                            host = host,
                            presetGroup = PaletteFamily.ALL,
                        )
                    }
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
            host.updateProxyConfig(ProxyConfig.DISABLED)
            host.close()
        }
    }

    @Test
    fun proxySettingsSheetShowsValidationBannerOnInvalidPort() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            host.updateProxyConfig(ProxyConfig.DISABLED)
            var dismissed = false

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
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
            assertEquals(ProxyConfig.DISABLED, host.proxyConfig.value)
            assertEquals(false, dismissed)
        } finally {
            host.close()
        }
    }

    @Test
    @Config(qualifiers = "+de")
    fun proxySettingsSheetRendersLocalizedValidationAndTestBannersInGerman() {
        val testApp = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(testApp)
        val closedHttpPort = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        try {
            host.updateProxyConfig(ProxyConfig.DISABLED)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ProxySettingsSheet(
                        host = host,
                        onDismiss = {},
                    )
                }
            }

            // 1. Direct connection test banner in German
            composeRule.onNodeWithTag("proxy_test_button").performClick()
            val expectedDirect = testApp.getString(app.linkpoint.viewer.R.string.settings_proxy_test_direct_active)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(androidx.compose.ui.test.hasText(expectedDirect)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("proxy_status_banner").performScrollTo().assertIsDisplayed()

            // 2. Invalid HTTP port validation banner in German
            composeRule.onNodeWithTag("proxy_http_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag("proxy_http_host_input").performScrollTo().performTextInput("127.0.0.1")
            composeRule.onNodeWithTag("proxy_http_port_input").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("proxy_http_port_input").performTextInput("70000")
            composeRule.onNodeWithTag("proxy_save_button").performClick()
            composeRule.waitForIdle()

            val expectedPortError = testApp.getString(
                app.linkpoint.viewer.R.string.settings_proxy_error_http_port_invalid,
                ProxyConfig.MIN_PORT,
                ProxyConfig.MAX_PORT,
            )
            composeRule.onNodeWithTag("proxy_status_banner").performScrollTo().assertIsDisplayed()
            assertTrue(
                "Expected German port validation banner: $expectedPortError",
                composeRule.onAllNodes(androidx.compose.ui.test.hasText(expectedPortError)).fetchSemanticsNodes().isNotEmpty(),
            )

            // 3. Unreachable HTTP proxy test banner in German without leaking exception details
            composeRule.onNodeWithTag("proxy_http_port_input").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("proxy_http_port_input").performTextInput(closedHttpPort.toString())
            composeRule.onNodeWithTag("proxy_test_button").performClick()

            val expectedOfflineReason = testApp.getString(app.linkpoint.feature.inventory.R.string.core_error_offline)
            val expectedUnreachable = testApp.getString(
                app.linkpoint.viewer.R.string.settings_proxy_test_http_unreachable,
                "127.0.0.1",
                closedHttpPort,
                expectedOfflineReason,
            )
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodes(androidx.compose.ui.test.hasText(expectedUnreachable)).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(
                composeRule.onAllNodes(
                    androidx.compose.ui.test.hasText("ConnectException", substring = true),
                ).fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                composeRule.onAllNodes(
                    androidx.compose.ui.test.hasText("Connection refused", substring = true),
                ).fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun proxySettingsSheetShowsRebindErrorWhenActiveSessionCannotReachSocks5() {
        val testApp = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(
            app = testApp,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val mockGrid = MockGrid().start()
        val closedSocksPort = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        try {
            host.updateProxyConfig(ProxyConfig.DISABLED)
            val loginGrid = Grid("local", "MockGrid", mockGrid.loginUrl)
            kotlinx.coroutines.runBlocking {
                val login = LoginClient.login(
                    host.capabilityHttp,
                    LoginRequest(
                        grid = loginGrid,
                        username = "Proxy Tester",
                        password = "secret",
                        deviceId = "dev-proxy-ui-test",
                    ),
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                host.session.connect(result = login, grid = loginGrid)
            }
            assertEquals(ConnectionState.CONNECTED, host.session.state.value)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ProxySettingsSheet(
                        host = host,
                        onDismiss = {},
                    )
                }
            }

            composeRule.onNodeWithTag("proxy_socks5_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag("proxy_socks5_host_input").performScrollTo().performTextInput("127.0.0.1")
            composeRule.onNodeWithTag("proxy_socks5_port_input").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("proxy_socks5_port_input").performScrollTo().performTextInput(closedSocksPort.toString())

            composeRule.onNodeWithTag("proxy_save_button").performClick()

            val expectedError = testApp.getString(R.string.settings_proxy_rebind_failed_banner)
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodes(androidx.compose.ui.test.hasText(expectedError)).fetchSemanticsNodes().isNotEmpty()
            }

            composeRule.onNodeWithTag("proxy_status_banner").performScrollTo().assertIsDisplayed()
            assertTrue(host.proxyConfig.value.socks5Enabled)
            assertEquals(closedSocksPort, host.proxyConfig.value.socks5Port)
            assertEquals(ConnectionState.CONNECTED, host.session.state.value)
        } finally {
            host.updateProxyConfig(ProxyConfig.DISABLED)
            host.close()
            mockGrid.close()
        }
    }

    @Test
    fun cyberpunkHighContrastStatusBannerUsesThemedFramingAndAssertiveLiveRegion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        var observedLook: ResolvedLook? = null
        try {
            host.updateProxyConfig(ProxyConfig.DISABLED)

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("material_design_dark"),
                    layout = LayoutPacks.CYBERPUNK,
                    highContrastOverride = true,
                ) {
                    observedLook = LocalLinkpointLook.current
                    ProxySettingsSheet(
                        host = host,
                        onDismiss = {},
                    )
                }
            }

            composeRule.onNodeWithTag("proxy_http_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag("proxy_http_host_input").performScrollTo().performTextInput("proxy.example.net")
            composeRule.onNodeWithTag("proxy_http_port_input").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("proxy_http_port_input").performTextInput("70000")
            composeRule.onNodeWithTag("proxy_save_button").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("proxy_status_banner")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.LiveRegion,
                        LiveRegionMode.Assertive,
                    ),
                )

            val look = requireNotNull(observedLook)
            assertTrue(look.highContrast)
            assertEquals(2.dp, look.controlBorderWidth)
            assertTrue(
                "Expected Cyberpunk banner shape to use CutCornerShape, got ${look.tileShape}",
                look.tileShape is CutCornerShape,
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun proxyStatusBannerTonesMeetWcagAaAndHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val proxyTones = listOf(
            StatusBadgeTone.POSITIVE,
            StatusBadgeTone.ERROR,
            StatusBadgeTone.NEUTRAL,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, lp, highContrast = highContrast)
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (tone in proxyTones) {
                    val bannerStyle = resolveThemedInlineStatusBannerStyle(
                        tone = tone,
                        look = look,
                        colorScheme = cs,
                        linkpointColors = lp,
                    )
                    val surfaceStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = bannerStyle.role,
                        containerColor = bannerStyle.containerColor,
                        borderColor = bannerStyle.borderColor,
                        allowRuleBorderRouting = false,
                    )
                    val border = requireNotNull(surfaceStyle.border) {
                        "${palette.key}(hc=$highContrast,$tone) expected non-null banner border"
                    }
                    if (highContrast) {
                        assertEquals(
                            "${palette.key}($tone) High Contrast border width must be 2.dp",
                            2.dp,
                            border.width,
                        )
                    }
                    val borderColor = (border.brush as? SolidColor)?.value
                    assertNotNull("${palette.key}(hc=$highContrast,$tone) expected SolidColor border", borderColor)

                    val bg = if (bannerStyle.containerColor.alpha < 1f) {
                        bannerStyle.containerColor.compositeOver(cs.surface)
                    } else {
                        bannerStyle.containerColor
                    }
                    val textRatio = ColorContrast.contrastRatio(bannerStyle.contentColor, bg)
                    val borderRatio = ColorContrast.compositedContrastRatio(borderColor!!, bg)
                    val tag = "${palette.key}(hc=$highContrast,$tone)"
                    if (textRatio < textFloor - 0.05) {
                        failures += "$tag text=${"%.2f".format(textRatio)}:1 < $textFloor"
                    }
                    if (borderRatio < chromeFloor - 0.05) {
                        failures += "$tag border=${"%.2f".format(borderRatio)}:1 < $chromeFloor"
                    }
                }
            }
        }

        assertTrue(
            "ProxySettingsSheet status banner contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscapeImeAnd2xFontScaleUnpinsChromeAndKeepsFormAndActionsReachable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        var dismissed = false
        try {
            host.updateProxyConfig(ProxyConfig())
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val baseDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                    ) {
                        ProxySettingsSheet(
                            host = host,
                            onDismiss = { dismissed = true },
                            modifier = Modifier.heightIn(max = 240.dp),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("proxy_settings_sheet").assertIsDisplayed()
            composeRule.onNodeWithTag("proxy_socks5_card").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("proxy_http_card").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("proxy_test_button")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("proxy_save_button")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("proxy_settings_close_button")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertTrue("Expected ProxySettingsSheet close button to invoke onDismiss", dismissed)
        } finally {
            host.close()
        }
    }

    @Test
    fun proxySettingsSheetRendersLcarsSectionHeadingsAndRadioRoleChips() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            host.updateProxyConfig(ProxyConfig(socks5Enabled = true, socks5Host = "127.0.0.1", socks5Port = 1080))
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.LCARS,
                ) {
                    ProxySettingsSheet(
                        host = host,
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val socks5Heading = app.getString(R.string.settings_proxy_socks5_section).uppercase()
            val httpHeading = app.getString(R.string.settings_proxy_http_section).uppercase()
            val otherHeading = app.getString(R.string.settings_proxy_other_section).uppercase()
            assertTrue(
                "Expected SOCKS5 section heading with heading semantics under LCARS",
                composeRule.onAllNodes(isHeading() and androidx.compose.ui.test.hasText(socks5Heading))
                    .fetchSemanticsNodes().isNotEmpty(),
            )
            assertTrue(
                "Expected HTTP section heading with heading semantics under LCARS",
                composeRule.onAllNodes(isHeading() and androidx.compose.ui.test.hasText(httpHeading))
                    .fetchSemanticsNodes().isNotEmpty(),
            )
            assertTrue(
                "Expected Other HTTP section heading with heading semantics under LCARS",
                composeRule.onAllNodes(isHeading() and androidx.compose.ui.test.hasText(otherHeading))
                    .fetchSemanticsNodes().isNotEmpty(),
            )

            val radioMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
            val _ = composeRule.onNodeWithTag("proxy_socks5_auth_none")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(radioMatcher)
            val _ = composeRule.onNodeWithTag("proxy_socks5_auth_user_pass")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(radioMatcher)
            val _ = composeRule.onNodeWithTag("proxy_other_http_direct")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(radioMatcher)
            val _ = composeRule.onNodeWithTag("proxy_other_http_http")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(radioMatcher)
            val _ = composeRule.onNodeWithTag("proxy_other_http_socks5")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(radioMatcher)
        } finally {
            host.close()
        }
    }
}
