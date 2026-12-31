package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.DetectedRentalSignal
import app.linkpoint.core.model.RentalDetectionSource
import app.linkpoint.core.model.RentalNoticeKind
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5AuthMode
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.firebase.FirebaseAccountRepository
import app.linkpoint.viewer.firebase.FirebaseAccountResult
import app.linkpoint.viewer.firebase.FirebaseAccountUser
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class PriorityFormImeTraversalComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingKeyboardController : SoftwareKeyboardController {
        var hideCount = 0
            private set

        override fun show() = Unit

        override fun hide() {
            hideCount++
        }
    }

    private class RecordingFocusManager(
        private val delegate: FocusManager,
    ) : FocusManager {
        var clearFocusCount = 0
            private set

        override fun clearFocus(force: Boolean) {
            clearFocusCount++
            delegate.clearFocus(force)
        }

        override fun moveFocus(focusDirection: FocusDirection): Boolean = delegate.moveFocus(focusDirection)
    }

    private class FakeFirebaseAccountRepository : FirebaseAccountRepository {
        override val isConfigured: Boolean = true
        val signInCalls = mutableListOf<Pair<String, String>>()
        private val state = MutableStateFlow<FirebaseAccountUser?>(null)

        private val fakeUser = FirebaseAccountUser(
            uid = "uid-1",
            email = "resident@example.com",
            displayName = "Resident",
            photoUrl = null,
            providerIds = listOf("password"),
        )

        override fun authState(): Flow<FirebaseAccountUser?> = state

        override suspend fun signInWithEmail(email: String, password: String): FirebaseAccountResult {
            signInCalls += email to password
            return FirebaseAccountResult.Success(fakeUser)
        }

        override suspend fun createAccountWithEmail(email: String, password: String): FirebaseAccountResult = FirebaseAccountResult.Success(fakeUser)

        override suspend fun signInWithGoogle(activityContext: Context): FirebaseAccountResult = FirebaseAccountResult.Success(fakeUser)

        override suspend fun signOut() = Unit
    }

    @Test
    fun firebaseAccountSettingsPanelTraversesEmailToPasswordAndValidatesDoneSubmit() {
        val repo = FakeFirebaseAccountRepository()
        val keyboardController = RecordingKeyboardController()
        var recordingFocusManager: RecordingFocusManager? = null

        composeRule.setContent {
            val focusManager = RecordingFocusManager(LocalFocusManager.current).also {
                recordingFocusManager = it
            }
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
                LocalFocusManager provides focusManager,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FirebaseAccountSettingsPanel(
                        accentColor = Color.Cyan,
                        collapsible = false,
                        expanded = true,
                        onToggleExpanded = null,
                        collapseToggleTestTag = null,
                        repository = repo,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val emailField = composeRule.onNodeWithTag("settings_firebase_account_email")
        val passwordField = composeRule.onNodeWithTag("settings_firebase_account_password")

        val _ = emailField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val _ = passwordField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

        // Blank submit via Done must dismiss keyboard without calling signInWithEmail.
        val _ = passwordField.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        passwordField.performImeAction()
        composeRule.waitForIdle()
        assertEquals(0, repo.signInCalls.size)
        assertEquals(1, keyboardController.hideCount)
        assertEquals(1, recordingFocusManager?.clearFocusCount)

        // Next on email moves focus to password; Done with both fields submits sign-in.
        emailField.performTextInput("resident@example.com")
        emailField.performImeAction()
        composeRule.waitForIdle()
        val _ = passwordField.assertIsFocused()

        passwordField.performTextInput("secret123")
        passwordField.performImeAction()
        composeRule.waitForIdle()

        assertEquals(listOf("resident@example.com" to "secret123"), repo.signInCalls)
        assertEquals(2, keyboardController.hideCount)
    }

    @Test
    fun proxySettingsSheetWiresNextAndDoneAcrossSocks5AndHttpFields() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            host.updateProxyConfig(
                ProxyConfig(
                    socks5Enabled = true,
                    socks5Host = "socks.example.com",
                    socks5Port = 1080,
                    socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
                    httpEnabled = true,
                    httpHost = "http.example.com",
                    httpPort = 8080,
                ),
            )
            val keyboardController = RecordingKeyboardController()

            composeRule.setContent {
                CompositionLocalProvider(
                    LocalSoftwareKeyboardController provides keyboardController,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ProxySettingsSheet(host = host, onDismiss = {})
                    }
                }
            }
            composeRule.waitForIdle()

            val socksHost = composeRule.onNodeWithTag("proxy_socks5_host_input")
            val socksPort = composeRule.onNodeWithTag("proxy_socks5_port_input")
            val socksUser = composeRule.onNodeWithTag("proxy_socks5_username_input")
            val socksPass = composeRule.onNodeWithTag("proxy_socks5_password_input")

            val _ = socksHost.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
            val _ = socksPort.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
            val _ = socksUser.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
            val _ = socksPass.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

            val _ = socksHost.performSemanticsAction(SemanticsActions.RequestFocus)
            socksHost.performImeAction()
            composeRule.waitForIdle()
            val _ = socksPort.assertIsFocused()

            socksPort.performImeAction()
            composeRule.waitForIdle()
            val _ = socksUser.assertIsFocused()

            socksUser.performImeAction()
            composeRule.waitForIdle()
            val _ = socksPass.assertIsFocused()

            socksPass.performImeAction()
            composeRule.waitForIdle()
            assertEquals(1, keyboardController.hideCount)

            val httpHost = composeRule.onNodeWithTag("proxy_http_host_input")
            val httpPort = composeRule.onNodeWithTag("proxy_http_port_input")
            val _ = httpHost.performScrollTo()
            val _ = httpHost.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
            val _ = httpPort.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

            val _ = httpHost.performSemanticsAction(SemanticsActions.RequestFocus)
            httpHost.performImeAction()
            composeRule.waitForIdle()
            val _ = httpPort.assertIsFocused()

            httpPort.performImeAction()
            composeRule.waitForIdle()
            assertEquals(2, keyboardController.hideCount)
        } finally {
            host.close()
        }
    }

    @Test
    fun landWatchdogConfirmDialogTraversesFieldsAndSubmitsOnDone() {
        var confirmedName = ""
        val signal = DetectedRentalSignal(
            source = RentalDetectionSource.OBJECT_IM,
            kind = RentalNoticeKind.RECEIPT_OR_RENEWAL,
            rentBoxName = "CasperLet Box #9",
            slurl = "https://maps.secondlife.com/secondlife/Harbor/120/60/25",
            amountLinden = 500,
            estimatedCycleDays = 7,
            estimatedExpiryUtcMs = 1_800_604_800_000L,
            detectedAtUtcMs = 1_800_000_000_000L,
            rawMessage = "Thank you for your payment",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RentLeaseConfirmDialog(
                    signal = signal,
                    onConfirm = { name, _, _, _ -> confirmedName = name },
                    onDismiss = {},
                    zoneId = ZoneOffset.UTC,
                )
            }
        }
        composeRule.waitForIdle()

        val nameField = composeRule.onNodeWithTag("rent_lease_confirm_name_field")
        val slurlField = composeRule.onNodeWithTag("rent_lease_confirm_slurl_field")
        val expiryField = composeRule.onNodeWithTag("rent_lease_confirm_expiry_field")
        val cycleField = composeRule.onNodeWithTag("rent_lease_confirm_cycle_field")

        val _ = nameField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val _ = slurlField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val _ = expiryField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val _ = cycleField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

        val _ = nameField.performSemanticsAction(SemanticsActions.RequestFocus)
        nameField.performImeAction()
        composeRule.waitForIdle()
        val _ = slurlField.assertIsFocused()

        slurlField.performImeAction()
        composeRule.waitForIdle()
        val _ = expiryField.assertIsFocused()

        expiryField.performImeAction()
        composeRule.waitForIdle()
        val _ = cycleField.assertIsFocused()

        cycleField.performImeAction()
        composeRule.waitForIdle()
        assertEquals("CasperLet Box #9", confirmedName)
    }

    @Test
    fun landWatchdogEditorDialogTraversesFieldsAndSkipsBlankSubmitOnDone() {
        var savedCount = 0
        val keyboardController = RecordingKeyboardController()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalSoftwareKeyboardController provides keyboardController,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RentLeaseEditorDialog(
                        initial = null,
                        defaultSlurl = "",
                        defaultParcelName = "",
                        onSave = { savedCount++ },
                        onDismiss = {},
                        zoneId = ZoneOffset.UTC,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val nameField = composeRule.onNodeWithTag("rent_lease_editor_name")
        val parcelField = composeRule.onNodeWithTag("rent_lease_editor_parcel")
        val slurlField = composeRule.onNodeWithTag("rent_lease_editor_slurl")
        val cycleField = composeRule.onNodeWithTag("rent_lease_editor_cycle")

        val _ = nameField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val _ = parcelField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val _ = slurlField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        val _ = cycleField.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

        // Blank box name should not auto-submit on Done, only dismiss keyboard.
        val _ = cycleField.performScrollTo()
        val _ = cycleField.performSemanticsAction(SemanticsActions.RequestFocus)
        cycleField.performImeAction()
        composeRule.waitForIdle()
        assertEquals(0, savedCount)
        assertEquals(1, keyboardController.hideCount)

        // Traverse from name -> parcel -> slurl -> cycle and submit once name is non-blank.
        val _ = nameField.performScrollTo()
        nameField.performTextInput("Beach House Box")
        nameField.performImeAction()
        composeRule.waitForIdle()
        val _ = parcelField.assertIsFocused()

        parcelField.performImeAction()
        composeRule.waitForIdle()
        val _ = slurlField.assertIsFocused()

        slurlField.performImeAction()
        composeRule.waitForIdle()
        val _ = cycleField.assertIsFocused()

        cycleField.performImeAction()
        composeRule.waitForIdle()
        assertEquals(1, savedCount)
    }

    @Test
    fun offlineGridAccountFieldsWireNextTraversalAndDone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "account")
            val keyboardController = RecordingKeyboardController()

            composeRule.setContent {
                CompositionLocalProvider(
                    LocalSoftwareKeyboardController provides keyboardController,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OfflineGridScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val firstName = composeRule.onNodeWithTag("offline_grid_first_name_input")
            val lastName = composeRule.onNodeWithTag("offline_grid_last_name_input")
            val password = composeRule.onNodeWithTag("offline_grid_password_input")

            val _ = firstName.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
            val _ = lastName.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
            val _ = password.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

            val _ = firstName.performSemanticsAction(SemanticsActions.RequestFocus)
            firstName.performImeAction()
            composeRule.waitForIdle()
            val _ = lastName.assertIsFocused()

            lastName.performImeAction()
            composeRule.waitForIdle()
            val _ = password.assertIsFocused()

            // Blank first name should only dismiss keyboard on Done.
            password.performImeAction()
            composeRule.waitForIdle()
            assertEquals(1, keyboardController.hideCount)
        } finally {
            host.close()
        }
    }

    @Test
    fun snapshotPreviewFlickrSectionWiresCredentialsTitleDescriptionAndTagsImeActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            val keyboardController = RecordingKeyboardController()
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalSoftwareKeyboardController provides keyboardController,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            SnapshotPreviewFlickrSection(
                                host = host,
                                rawBitmap = null,
                                effectiveResolution = SnapshotResolution.entries.first(),
                                effectiveCustomSize = CustomSnapshotSize(1280, 720),
                                framingMode = SnapshotFramingMode.entries.first(),
                                showPostcardBadge = false,
                                is360Panorama = false,
                                deviceTier = DeviceTier.STANDARD,
                                snapshotMetadata = SnapshotMetadata(),
                                includeLocation = false,
                                onIncludeLocationChange = {},
                                posting = false,
                                onPostingChange = {},
                                onActiveJobChange = {},
                                enabled = true,
                                inlineStatus = null,
                                inlineStatusIsError = false,
                                onInlineStatus = { _, _ -> },
                                onStatusMessage = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // API key fields are shown by default when no built-in credentials are configured.
            val apiKey = composeRule.onNodeWithTag("snapshot_preview_flickr_api_key")
            val apiSecret = composeRule.onNodeWithTag("snapshot_preview_flickr_api_secret")
            val _ = apiKey.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
            val _ = apiSecret.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

            val _ = apiKey.performSemanticsAction(SemanticsActions.RequestFocus)
            apiKey.performImeAction()
            composeRule.waitForIdle()
            val _ = apiSecret.assertIsFocused()

            // Blank credentials on Done only dismisses keyboard.
            apiSecret.performImeAction()
            composeRule.waitForIdle()
            assertEquals(1, keyboardController.hideCount)

            // Title -> Description traversal and Tags Done dismissal.
            val title = composeRule.onNodeWithTag("snapshot_preview_flickr_title")
            val description = composeRule.onNodeWithTag("snapshot_preview_flickr_description")
            val tags = composeRule.onNodeWithTag("snapshot_preview_flickr_tags")

            val _ = title.performScrollTo()
            val _ = title.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
            val _ = title.performSemanticsAction(SemanticsActions.RequestFocus)
            title.performImeAction()
            composeRule.waitForIdle()
            val _ = description.assertIsFocused()
            val _ = description.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Default))

            val _ = tags.performScrollTo()
            val _ = tags.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
            val _ = tags.performSemanticsAction(SemanticsActions.RequestFocus)
            tags.performImeAction()
            composeRule.waitForIdle()
            assertEquals(2, keyboardController.hideCount)
        } finally {
            host.close()
        }
    }
}
