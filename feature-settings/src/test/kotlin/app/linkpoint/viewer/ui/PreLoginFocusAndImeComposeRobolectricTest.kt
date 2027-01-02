package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.DiscoveredLanGrid
import app.linkpoint.viewer.LanGridDiscoveryClient
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
class PreLoginFocusAndImeComposeRobolectricTest {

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

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        val host = ViewerHost(app, prefs)
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host
    }

    private fun noOpDiscoveryClientFactory(): (Context) -> LanGridDiscoveryClient = {
        object : LanGridDiscoveryClient {
            override fun start(
                onGridsChanged: (List<DiscoveredLanGrid>) -> Unit,
                onScanningChanged: (Boolean) -> Unit,
            ) = Unit

            override fun stop() = Unit
        }
    }

    private fun noopCallbacks(
        onNameChange: (String) -> Unit = {},
        onPasswordChange: (String) -> Unit = {},
        onMfaChange: (String) -> Unit = {},
        onCustomStartInputChange: (String) -> Unit = {},
        onRequestAddCustomGrid: () -> Unit = {},
        onRequestCredentialManager: (Boolean) -> Unit = {},
        onRememberMeChange: (Boolean) -> Unit = {},
        onSavePasswordChange: (Boolean) -> Unit = {},
        onSaveProfile: () -> Unit = {},
        onOpenOfflineBuildStudio: () -> Unit = {},
    ): LoginFormCallbacks = LoginFormCallbacks(
        onShowDisconnectChatSheetChange = {},
        onSelectLoginMode = {},
        onSelectAccount = { _, _ -> },
        onSelectCustomProfile = {},
        onRequestRemoveAccount = { _, _ -> },
        onSelectGrid = {},
        onEditCustomGrid = {},
        onDeleteCustomGrid = {},
        onRequestAddCustomGrid = onRequestAddCustomGrid,
        onNameChange = onNameChange,
        onPasswordChange = onPasswordChange,
        onBeforeSubmitLogin = {},
        onTogglePasswordVisible = {},
        onMfaChange = onMfaChange,
        onRequestCredentialManager = onRequestCredentialManager,
        onRequestBiometricUnlock = { _, _ -> },
        onStartMenuChange = {},
        onSelectPresetStart = {},
        onSelectFavorite = {},
        onSelectRecent = {},
        onSelectCustomMode = {},
        onCustomStartInputChange = onCustomStartInputChange,
        onApplyScannedSlurl = { _, _ -> },
        onConfirmScannedLocalRegion = {},
        onRememberMeChange = onRememberMeChange,
        onSavePasswordChange = onSavePasswordChange,
        onClearSavedPassword = {},
        onTosAcceptedChange = {},
        onSaveProfile = onSaveProfile,
        onOpenOfflineHub = {},
        onOpenOfflineBuildStudio = onOpenOfflineBuildStudio,
    )

    private fun buildFormState(
        grid: Grid = Grid.AGNI,
        name: String = "Test Resident",
        password: String = "secret",
        mfa: String = "",
        working: Boolean = false,
        ui: LoginUi = LoginUi.Idle,
        customStartMode: Boolean = false,
        customStartInput: String = "",
        passwordFocusRequester: FocusRequester = FocusRequester(),
        mfaFocusRequester: FocusRequester = FocusRequester(),
        customStartFocusRequester: FocusRequester = FocusRequester(),
    ): LoginFormViewState = LoginFormViewState(
        grid = grid,
        gridKey = grid.key,
        presetGrids = Grid.ONLINE_PRESETS,
        customGrids = emptyList(),
        allCustomGrids = emptyList(),
        offlineCustomWorlds = emptyList(),
        savedAccounts = emptyList(),
        name = name,
        password = password,
        passwordVisible = false,
        passwordOptional = false,
        passwordEditedManually = false,
        rememberMe = true,
        savePassword = false,
        mfa = mfa,
        tosAccepted = true,
        working = working,
        ui = ui,
        localGridStatus = LocalGridStatus.Stopped,
        pendingInboundUpload = null,
        pendingInboundTextShare = null,
        pendingShortcutAction = null,
        autoReconnectState = AutoReconnectState.Idle,
        disconnectNotice = null,
        hasRetainedDisconnectChat = false,
        showDisconnectChatSheet = false,
        start = "last",
        customStartMode = customStartMode,
        customStartInput = customStartInput,
        selectedDest = null,
        selectedFavoriteName = null,
        favoriteOptions = emptyList(),
        recentOptions = emptyList(),
        hostRecentTeleports = emptyList(),
        startMenu = false,
        credentialManagerLoading = false,
        hasSavedPasswordForAccount = false,
        unlockedAccountKey = null,
        biometricAccountUnlockEnabled = false,
        biometricUnlockError = null,
        biometricUnlockFeedback = null,
        biometricUnlockToken = 0L,
        biometricUnlockAnnounce = false,
        saveProfileFeedbackMessage = null,
        saveProfileFeedbackIsError = false,
        saveProfileFeedbackToken = 0L,
        passwordFocusRequester = passwordFocusRequester,
        mfaFocusRequester = mfaFocusRequester,
        customStartFocusRequester = customStartFocusRequester,
        hasOfflineData = false,
    )

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.leaveWorld()
            host.close()
        }
        createdHosts.clear()
    }

    @Test
    fun passwordImeNextFocusesMfaInputSkippingIntermediateButtons() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                val passwordFocusRequester = remember { FocusRequester() }
                val mfaFocusRequester = remember { FocusRequester() }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LoginCredentialsFieldsSection(
                        gridKey = Grid.AGNI.key,
                        name = "Test Resident",
                        onNameChange = {},
                        password = "secret",
                        onPasswordChange = {},
                        passwordVisible = false,
                        onTogglePasswordVisible = {},
                        passwordOptional = false,
                        working = false,
                        credentialManagerLoading = false,
                        hasSavedPasswordForAccount = false,
                        unlockedAccountKey = null,
                        biometricAccountUnlockEnabled = false,
                        biometricUnlockError = null,
                        biometricUnlockFeedback = null,
                        biometricUnlockToken = 0L,
                        biometricUnlockAnnounce = false,
                        passwordFocusRequester = passwordFocusRequester,
                        needsMfa = LoginUi.NeedsMfa(message = "Enter 6-digit code"),
                        showMfaField = true,
                        mfa = "",
                        onMfaChange = {},
                        canSubmit = true,
                        onSubmitLogin = {},
                        onRequestCredentialManager = {},
                        onRequestBiometricUnlock = { _, _ -> },
                        mfaFocusRequester = mfaFocusRequester,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("login_password_input")
            .performScrollTo()
            .performClick()
            .assertIsFocused()
            .performImeAction()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_mfa_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("login_password_visibility_button").assertIsNotFocused()
        val _ = composeRule.onNodeWithTag("login_use_saved_credential_button").assertIsNotFocused()
    }

    @Test
    fun customStartInputImeDoneSubmitsOnlyWhenCanSubmitIsTrue() {
        val host = createHost("pre_login_custom_start_done_test")
        var canSubmitState by mutableStateOf(false)
        var submitCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                val customStartFocusRequester = remember { FocusRequester() }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LoginStartLocationSection(
                        host = host,
                        start = "uri:Ahern&128&128&30",
                        customStartMode = true,
                        customStartInput = "Ahern/128/128/30",
                        selectedDest = null,
                        selectedFavoriteName = null,
                        favoriteOptions = emptyList(),
                        recentOptions = emptyList(),
                        startMenu = false,
                        working = false,
                        onStartMenuChange = {},
                        onSelectPresetStart = {},
                        onSelectFavorite = {},
                        onSelectRecent = {},
                        onSelectCustomMode = {},
                        onCustomStartInputChange = {},
                        onApplyScannedSlurl = { _, _ -> },
                        onConfirmScannedLocalRegion = {},
                        customStartFocusRequester = customStartFocusRequester,
                        canSubmit = canSubmitState,
                        onSubmitLogin = { submitCount += 1 },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("login_custom_start_input")
            .performScrollTo()
            .performClick()
            .assertIsFocused()
            .performImeAction()
        composeRule.waitForIdle()
        assertEquals(0, submitCount)

        canSubmitState = true
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("login_custom_start_input").performImeAction()
        composeRule.waitForIdle()
        assertEquals(1, submitCount)
    }

    @Test
    fun postureTransitionRestoresFocusOnMfaAndCustomStartInputs() {
        val host = createHost("pre_login_posture_restore_test")
        var posture by mutableStateOf(WindowPostureState.FLAT)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 410, top = 0, right = 430, bottom = 768),
            isSeparating = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                CompositionLocalProvider(LocalWindowPosture provides posture) {
                    val passwordFocusRequester = remember { FocusRequester() }
                    val mfaFocusRequester = remember { FocusRequester() }
                    val customStartFocusRequester = remember { FocusRequester() }
                    val state = remember(passwordFocusRequester, mfaFocusRequester, customStartFocusRequester) {
                        buildFormState(
                            ui = LoginUi.NeedsMfa(message = "Enter 6-digit code"),
                            customStartMode = true,
                            customStartInput = "Ahern/128/128/30",
                            passwordFocusRequester = passwordFocusRequester,
                            mfaFocusRequester = mfaFocusRequester,
                            customStartFocusRequester = customStartFocusRequester,
                        )
                    }
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        LoginFormCard(
                            host = host,
                            state = state,
                            callbacks = noopCallbacks(),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("login_mfa_input")
            .performScrollTo()
            .performClick()
            .assertIsFocused()

        posture = bookPosture
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_mfa_input").assertIsFocused()

        val _ = composeRule.onNodeWithTag("login_custom_start_input")
            .performScrollTo()
            .performClick()
            .assertIsFocused()

        posture = WindowPostureState.FLAT
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_custom_start_input").assertIsFocused()
    }

    @Test
    fun addCustomGridDialogAddModeUriNextFocusesLabelAndDoneSubmits() {
        val added = mutableListOf<Pair<String, String>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                AddCustomGridDialog(
                    onDismiss = {},
                    onAddGrid = { rawUri, nickname ->
                        added += rawUri to nickname
                    },
                    discoveryClientFactory = noOpDiscoveryClientFactory(),
                )
            }
        }

        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performClick()
            .performTextInput("https://grid.example.org:8002/")
        composeRule.onNodeWithTag("custom_grid_uri_input").performImeAction()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("custom_grid_label_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch").assertIsNotFocused()
        val _ = composeRule.onNodeWithTag("custom_grid_allow_insecure_tls_switch").assertIsNotFocused()

        composeRule.onNodeWithTag("custom_grid_label_input")
            .performTextInput("Example Grid")
        composeRule.onNodeWithTag("custom_grid_label_input").performImeAction()
        composeRule.waitForIdle()

        assertEquals(listOf("https://grid.example.org:8002/" to "Example Grid"), added)
    }

    @Test
    fun addCustomGridDialogEditModeUriNextFocusesLabelAndDoneValidatesAndSaves() {
        val existing = Grid(
            key = "custom_example",
            label = "Example Grid",
            loginUrl = "https://grid.example.org:8002/",
        )
        val saved = mutableListOf<Triple<String, String, String>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                AddCustomGridDialog(
                    onDismiss = {},
                    onAddGrid = { _, _ -> },
                    discoveryClientFactory = noOpDiscoveryClientFactory(),
                    editingGrid = existing,
                    onSaveEditedGrid = { key, rawUri, nickname, _, _ ->
                        saved += Triple(key, rawUri, nickname)
                    },
                )
            }
        }

        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performClick()
            .performImeAction()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("custom_grid_label_input").assertIsFocused()

        // Cleartext http:// without allowCleartextCaps enabled must be rejected by EndpointPolicy on Done.
        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performClick()
            .performTextClearance()
        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performTextInput("http://grid.example.org:8002/")
        composeRule.onNodeWithTag("custom_grid_label_input")
            .performClick()
            .performImeAction()
        composeRule.waitForIdle()

        assertTrue("Expected cleartext URI submission via Done to be blocked", saved.isEmpty())
        val _ = composeRule.onNodeWithTag("custom_grid_error", useUnmergedTree = true).assertIsDisplayed()

        // Valid HTTPS URI submits via Done.
        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performClick()
            .performTextClearance()
        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performTextInput("https://grid.example.org:8002/")
        composeRule.onNodeWithTag("custom_grid_label_input")
            .performClick()
            .performImeAction()
        composeRule.waitForIdle()

        assertEquals(
            listOf(Triple("custom_example", "https://grid.example.org:8002/", "Example Grid")),
            saved,
        )
    }

    @Test
    fun offlineWorldDisplayNameImeDoneEntersWorldOnlyWhenNotWorking() {
        val host = createHost("pre_login_offline_world_done_test")
        var working by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                val state = buildFormState(
                    grid = Grid.MY_WORLD,
                    name = "Offline Explorer",
                    working = working,
                )
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LoginFormCard(
                        host = host,
                        state = state,
                        callbacks = noopCallbacks(),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("world_display_name_input")
            .performScrollTo()
            .performClick()
            .assertIsFocused()
            .performImeAction()
        composeRule.waitForIdle()
        assertNull("Expected IME Done to be ignored while working", host.worldSession.value)

        working = false
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_display_name_input").performImeAction()
        composeRule.waitForIdle()
        assertEquals("Offline Explorer", host.worldSession.value?.displayName)
    }

    @Test
    fun gridSplashPanelWebDialogMountsInsideImePaddedModalOverlay() {
        val host = createHost("pre_login_grid_splash_modal_test")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                GridSplashPanel(
                    host = host,
                    grid = Grid.AGNI,
                    selectedDestination = null,
                    onSelectDestination = {},
                    onClearDestination = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("grid_splash_open_button")
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_splash_web_dialog_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_splash_web_dialog").assertIsDisplayed()
    }

    @Test
    fun startLocationDropdownSectionHeadersRespectLayoutUppercaseHeaders() {
        val host = createHost("pre_login_start_dropdown_headers_test")
        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        val favoriteOption = LoginStartOption(
            title = "Ahern Plaza",
            subtitle = "Ahern (128, 128, 24)",
            startUri = "uri:Ahern&128&128&24",
            destination = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 24),
        )
        val recentOption = LoginStartOption(
            title = "Morris Beach",
            subtitle = "Morris (64, 64, 22)",
            startUri = "uri:Morris&64&64&22",
            destination = SlurlDestination(region = "Morris", x = 64, y = 64, z = 22),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(""),
                layout = activeLayout,
            ) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LoginStartLocationSection(
                        host = host,
                        start = "last",
                        customStartMode = false,
                        customStartInput = "",
                        selectedDest = null,
                        selectedFavoriteName = null,
                        favoriteOptions = listOf(favoriteOption),
                        recentOptions = listOf(recentOption),
                        startMenu = true,
                        working = false,
                        onStartMenuChange = {},
                        onSelectPresetStart = {},
                        onSelectFavorite = {},
                        onSelectRecent = {},
                        onSelectCustomMode = {},
                        onCustomStartInputChange = {},
                        onApplyScannedSlurl = { _, _ -> },
                        onConfirmScannedLocalRegion = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_start_section_favorites")
            .assertIsDisplayed()
            .assertTextEquals("Favorites")
        val _ = composeRule.onNodeWithTag("login_start_section_recent")
            .assertIsDisplayed()
            .assertTextEquals("Recent locations")

        activeLayout = LayoutPacks.TERMINAL
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_start_section_favorites")
            .assertIsDisplayed()
            .assertTextEquals("FAVORITES")
        val _ = composeRule.onNodeWithTag("login_start_section_recent")
            .assertIsDisplayed()
            .assertTextEquals("RECENT LOCATIONS")
    }

    @Test
    fun compactPhoneGridModeLiftsLogInAboveCollapsedSecondaryOptionsAndRevealsAllOnExpand() {
        val host = createHost("pre_login_compact_cta_order_test")
        var addCustomGridClicks = 0
        var savedCredentialClicks = 0
        var rememberNameToggles = 0
        var savePasswordToggles = 0
        var saveProfileClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                CompositionLocalProvider(LocalLinkpointWindowClass provides LinkpointWindowClass.COMPACT_DEFAULT) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        LoginFormCard(
                            host = host,
                            state = buildFormState(grid = Grid.AGNI),
                            callbacks = noopCallbacks(
                                onRequestAddCustomGrid = { addCustomGridClicks += 1 },
                                onRequestCredentialManager = { savedCredentialClicks += 1 },
                                onRememberMeChange = { rememberNameToggles += 1 },
                                onSavePasswordChange = { savePasswordToggles += 1 },
                                onSaveProfile = { saveProfileClicks += 1 },
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Primary flow renders credentials, ToS, and Log In first; secondary controls stay collapsed.
        val _ = composeRule.onNodeWithTag("login_grid_selector").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_name_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_password_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_tos_checkbox").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_submit_button").assertIsDisplayed()
        val tosBounds = composeRule.onNodeWithTag("login_tos_checkbox").getUnclippedBoundsInRoot()
        val submitBounds = composeRule.onNodeWithTag("login_submit_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected login_submit_button (${submitBounds.top}) directly after login_tos_checkbox (${tosBounds.bottom})",
            submitBounds.top >= tosBounds.bottom,
        )

        composeRule.onNodeWithTag("login_add_custom_grid").assertDoesNotExist()
        composeRule.onNodeWithTag("login_use_saved_credential_button").assertDoesNotExist()
        composeRule.onNodeWithTag("login_start_selector").assertDoesNotExist()
        composeRule.onNodeWithTag("login_scan_qr_button").assertDoesNotExist()
        composeRule.onNodeWithTag("login_remember_name_checkbox").assertDoesNotExist()
        composeRule.onNodeWithTag("login_save_password_checkbox").assertDoesNotExist()
        composeRule.onNodeWithTag("login_save_profile_button").assertDoesNotExist()
        composeRule.onNodeWithTag("login_offline_build_studio_button").assertDoesNotExist()

        // Expanding the disclosure reveals all secondary utilities with working callbacks.
        val toggle = composeRule.onNodeWithTag("login_secondary_options_toggle")
        val _ = toggle.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_add_custom_grid").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("login_use_saved_credential_button").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("login_start_selector").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_scan_qr_button").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_remember_name_checkbox").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("login_save_password_checkbox").performScrollTo().assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("login_save_profile_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("login_offline_build_studio_button").assertDoesNotExist()

        assertEquals(1, addCustomGridClicks)
        assertEquals(1, savedCredentialClicks)
        assertEquals(1, rememberNameToggles)
        assertEquals(1, savePasswordToggles)
        assertEquals(1, saveProfileClicks)
    }

    @Test
    fun compactPhoneSecondaryOptionsAutoExpandOnCustomStartErrorAndQrNotice() {
        val host = createHost("pre_login_compact_auto_expand_test")
        var customStartMode by mutableStateOf(false)
        var customStartInput by mutableStateOf("")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                CompositionLocalProvider(LocalLinkpointWindowClass provides LinkpointWindowClass.COMPACT_DEFAULT) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        LoginFormCard(
                            host = host,
                            state = buildFormState(
                                grid = Grid.AGNI,
                                customStartMode = customStartMode,
                                customStartInput = customStartInput,
                            ),
                            callbacks = noopCallbacks(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("login_custom_start_input").assertDoesNotExist()
        composeRule.onNodeWithTag("login_qr_scan_notice").assertDoesNotExist()

        // Invalid custom start input auto-expands the secondary disclosure immediately.
        composeRule.runOnUiThread {
            customStartMode = true
            customStartInput = "Invalid/Region/Path"
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_custom_start_input").performScrollTo().assertIsDisplayed()

        // Clear custom start error and collapse, then emit a disconnected QR pass payload.
        composeRule.runOnUiThread {
            customStartMode = false
            customStartInput = ""
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_secondary_options_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("login_scan_qr_button").assertDoesNotExist()

        composeRule.runOnUiThread {
            host.pendingDisconnectedPassPayload.value = PairingPayload.ResidentPass(
                agentId = java.util.UUID(1L, 2L),
                displayName = "Nova Resident",
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_qr_scan_notice").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun offlineModeRendersOfflineBuildStudioBelowEnterWorldAndInvokesCallback() {
        val host = createHost("pre_login_offline_build_studio_tab_test")
        var openStudioClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                CompositionLocalProvider(LocalLinkpointWindowClass provides LinkpointWindowClass.COMPACT_DEFAULT) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        LoginFormCard(
                            host = host,
                            state = buildFormState(grid = Grid.MY_WORLD),
                            callbacks = noopCallbacks(
                                onOpenOfflineBuildStudio = { openStudioClicks += 1 },
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val enterButton = composeRule.onNodeWithTag("world_enter_button").performScrollTo().assertIsDisplayed()
        val studioButton = composeRule.onNodeWithTag("login_offline_build_studio_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val enterBounds = enterButton.getUnclippedBoundsInRoot()
        val studioBounds = studioButton.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected login_offline_build_studio_button (${studioBounds.top}) below world_enter_button (${enterBounds.bottom})",
            studioBounds.top >= enterBounds.bottom,
        )

        val _ = studioButton.performClick()
        assertEquals(1, openStudioClicks)
    }
}
