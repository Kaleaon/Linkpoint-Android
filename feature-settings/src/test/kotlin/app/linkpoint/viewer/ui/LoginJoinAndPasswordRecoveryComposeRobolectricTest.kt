package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.data.savedPassword
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoginJoinAndPasswordRecoveryComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUpResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSettingsR.string.shell_login_add_grid
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.leaveWorld()
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(prefsName: String): Pair<ViewerHost, Prefs> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        val host = ViewerHost(app, prefs)
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host to prefs
    }

    @Test
    fun inlineForgotPasswordAndCreateAccountRenderPreFailureAndRespectWorkingState() {
        val (host, _) = createHost("login_inline_recovery_test")
        val openedUris = mutableListOf<String>()
        var createAccountClicks = 0
        var working by mutableStateOf(false)
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                val _ = openedUris.add(uri)
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalUriHandler provides fakeUriHandler) {
                LinkpointTheme(palette = Palettes.byKey("")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        LoginSubmitAndFooterSection(
                            host = host,
                            grid = Grid.AGNI,
                            ui = LoginUi.Idle,
                            needsMfa = null,
                            working = working,
                            canSubmit = true,
                            submitBlocker = null,
                            hasOfflineData = false,
                            savePassword = false,
                            savedAccounts = emptyList(),
                            allCustomGrids = emptyList(),
                            hostRecentTeleports = emptyList(),
                            biometricAccountUnlockEnabled = false,
                            saveProfileFeedbackMessage = null,
                            saveProfileFeedbackIsError = false,
                            saveProfileFeedbackToken = 0L,
                            onSaveProfile = {},
                            onSubmitLogin = {},
                            onOpenOfflineHub = {},
                            onRequestCreateAccount = { createAccountClicks++ },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("login_offline_build_studio_button").assertDoesNotExist()
        val submitBounds = composeRule.onNodeWithTag("login_submit_button").getUnclippedBoundsInRoot()
        val saveProfileBounds = composeRule.onNodeWithTag("login_save_profile_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected login_submit_button (${submitBounds.bottom}) above login_save_profile_button (${saveProfileBounds.top})",
            submitBounds.bottom <= saveProfileBounds.top,
        )

        composeRule.onNodeWithTag("login_create_account_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        // Create Account opens the in-app sheet callback instead of launching the browser directly.
        assertEquals(1, createAccountClicks)
        assertTrue(openedUris.isEmpty())

        composeRule.onNodeWithTag("login_forgot_password_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(listOf(Grid.AGNI.passwordUrl), openedUris)

        // While login is working, both Create Account and Forgot Password are disabled.
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { working = true }
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("login_create_account_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("login_forgot_password_button").assertIsNotEnabled()
    }

    @Test
    fun inlineForgotPasswordHidesWhenAbsentOrInOfflineWorldMode() {
        val (host, _) = createHost("login_inline_recovery_hidden_test")
        val offlineWorld = Grid(
            key = "offline-world",
            label = "Offline World",
            loginUrl = "",
            registerUrl = "https://example.org/register",
            passwordUrl = "https://example.org/reset",
            kind = DestinationKind.LINKPOINT_WORLD,
        )
        var currentGrid by mutableStateOf(Grid.OSGRID)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LoginSubmitAndFooterSection(
                        host = host,
                        grid = currentGrid,
                        ui = LoginUi.Idle,
                        needsMfa = null,
                        working = false,
                        canSubmit = true,
                        submitBlocker = null,
                        hasOfflineData = false,
                        savePassword = false,
                        savedAccounts = emptyList(),
                        allCustomGrids = emptyList(),
                        hostRecentTeleports = emptyList(),
                        biometricAccountUnlockEnabled = false,
                        saveProfileFeedbackMessage = null,
                        saveProfileFeedbackIsError = false,
                        saveProfileFeedbackToken = 0L,
                        onSaveProfile = {},
                        onSubmitLogin = {},
                        onOpenOfflineHub = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("login_forgot_password_button").assertDoesNotExist()
        composeRule.onNodeWithTag("login_create_account_button").assertDoesNotExist()

        composeRule.runOnUiThread { currentGrid = offlineWorld }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("login_forgot_password_button").assertDoesNotExist()
        composeRule.onNodeWithTag("login_create_account_button").assertDoesNotExist()
    }

    @Test
    fun joinAccountSheetHandlesJoinHandoffLegalLinksBrowserFallbackAndCloseWithoutPersisting() {
        val (host, prefs) = createHost("join_account_sheet_handoff_test")
        val openedExternal = mutableListOf<String>()
        var sheetOpen by mutableStateOf(true)
        var prefilledName by mutableStateOf("")
        var prefilledPassword by mutableStateOf("")
        var savePassword by mutableStateOf(false)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(""), layout = LayoutPacks.LCARS) {
                if (sheetOpen) {
                    JoinAccountSheet(
                        host = host,
                        grid = Grid.AGNI,
                        registerUrl = Grid.AGNI.registerUrl,
                        onDismiss = {
                            dismissCount++
                            sheetOpen = false
                        },
                        onJoinComplete = { username, password ->
                            prefilledName = username
                            prefilledPassword = password
                            sheetOpen = false
                        },
                        onOpenExternalUrl = { url ->
                            val _ = openedExternal.add(url)
                        },
                        webContentOverride = { onJoinFlowUri ->
                            Column {
                                Button(
                                    onClick = {
                                        onJoinFlowUri(
                                            "secondlife:///app/floaterjoin/join/Nova%20Resident/s3cr3t%2B1",
                                        )
                                    },
                                    modifier = Modifier.testTag("test_emit_join_uri"),
                                ) {
                                    Text("Emit Join")
                                }
                                Button(
                                    onClick = {
                                        onJoinFlowUri("secondlife:///app/floaterjoin/close")
                                    },
                                    modifier = Modifier.testTag("test_emit_close_uri"),
                                ) {
                                    Text("Emit Close")
                                }
                            }
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("join_account_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("lcars_panel_spine").assertIsDisplayed()
        composeRule.onNodeWithTag("tool_panel_chrome_header").assertIsDisplayed()
        composeRule.onNodeWithTag("join_account_sheet_title").assertIsDisplayed()
        composeRule.onNodeWithTag("join_account_sheet_origin").assertIsDisplayed()
        composeRule.onNodeWithTag("join_account_sheet_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("join_account_sheet_close_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("join_account_sheet_open_browser_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("join_account_sheet_tos_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("join_account_sheet_tc_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("join_account_sheet_privacy_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(
            listOf(
                Grid.AGNI.registerUrl,
                JoinFlowUriParser.TERMS_OF_SERVICE_URL,
                JoinFlowUriParser.TERMS_AND_CONDITIONS_URL,
                JoinFlowUriParser.PRIVACY_POLICY_URL,
            ),
            openedExternal,
        )
        composeRule.onNodeWithTag("join_account_sheet_status_notice").assertIsDisplayed()

        // Emit floaterjoin/join handoff: populates in-memory credentials, closes sheet, never persists.
        composeRule.onNodeWithTag("test_emit_join_uri").performClick()
        composeRule.waitForIdle()
        assertEquals("Nova Resident", prefilledName)
        assertEquals("s3cr3t+1", prefilledPassword)
        assertFalse(savePassword)
        assertFalse(prefs.hasSavedPassword(Grid.AGNI.key, "Nova Resident"))
        assertEquals("", prefs.savedPassword(Grid.AGNI.key, "Nova Resident"))
        composeRule.onNodeWithTag("join_account_sheet").assertDoesNotExist()

        // Reopen and emit floaterjoin/close: dismisses cleanly.
        composeRule.runOnUiThread { sheetOpen = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_emit_close_uri").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("join_account_sheet").assertDoesNotExist()
    }

    @Test
    fun joinAccountSheetPreservesWebContentUnderCompactChromeUnifiedScroll() {
        val (host, _) = createHost("join_account_sheet_unified_scroll_test")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(""), layout = LayoutPacks.LCARS) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides true) {
                    JoinAccountSheet(
                        host = host,
                        grid = Grid.AGNI,
                        registerUrl = Grid.AGNI.registerUrl,
                        onDismiss = {},
                        onJoinComplete = { _, _ -> },
                        webContentOverride = {
                            Text(
                                text = "Registration WebView Content",
                                modifier = Modifier.testTag("test_unified_scroll_web_content"),
                            )
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("join_account_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("lcars_panel_spine").assertIsDisplayed()
        composeRule.onNodeWithTag("tool_panel_chrome_header").assertIsDisplayed()
        composeRule.onNodeWithTag("test_unified_scroll_web_content").assertIsDisplayed()
    }
}
