package app.linkpoint.viewer.ui

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.ProbedGridInfo
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.viewer.DiscoveredLanGrid
import app.linkpoint.viewer.LanGridDiscoveryClient
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointFocusIndication
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class CustomGridManagementComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun advanceManualFrames(count: Int = 3) {
        Snapshot.sendApplyNotifications()
        for (i in 0 until count) {
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    @Test
    fun countAffectedSavedAccountsMatchesExclusiveAndSharedScopes() {
        val alpha = Grid(
            key = "custom-alpha",
            label = "Alpha Grid",
            loginUrl = "https://alpha.example.test:8002/",
        )
        val beta = Grid(
            key = "custom-beta",
            label = "Beta Grid",
            loginUrl = "https://beta.example.test:8002/",
        )
        val alphaAlias = Grid(
            key = "custom-alpha-alias",
            label = "Alpha Alias",
            loginUrl = "https://alpha.example.test:8002/",
        )

        val accounts = listOf(
            SavedAccountProfile(gridKey = "custom-alpha", gridLabel = "Alpha Grid", residentName = "Alice Tester"),
            SavedAccountProfile(gridKey = "custom-alpha", gridLabel = "Alpha Grid", residentName = "Bob Tester"),
            SavedAccountProfile(gridKey = "custom-beta", gridLabel = "Beta Grid", residentName = "Carol Tester"),
            SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Dana Resident"),
        )

        assertEquals(2, countAffectedSavedAccountsForCustomGrid(alpha, listOf(alpha, beta), accounts))
        assertEquals(1, countAffectedSavedAccountsForCustomGrid(beta, listOf(alpha, beta), accounts))
        assertEquals(0, countAffectedSavedAccountsForCustomGrid(alpha, listOf(alpha, beta), emptyList()))

        // When another custom grid shares the same canonical cache key, only profiles explicitly bound to the deleted key count.
        assertEquals(0, countAffectedSavedAccountsForCustomGrid(alphaAlias, listOf(alpha, alphaAlias), accounts))
        assertEquals(2, countAffectedSavedAccountsForCustomGrid(alpha, listOf(alpha, alphaAlias), accounts))
    }

    @Test
    fun loginScreenDeleteCustomGridRequiresConfirmationAndRespectsCancelThenConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val customGrid = Grid(
            key = "custom-confirm-test",
            label = "Confirm Test Grid",
            loginUrl = "https://confirm-grid.example.test:8002/",
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()
        host.selectActiveGrid(customGrid.key)
        val _ = host.prefs.upsertSavedAccount(
            SavedAccountProfile(gridKey = customGrid.key, gridLabel = customGrid.label, residentName = "Alice Tester"),
        )
        val _ = host.prefs.upsertSavedAccount(
            SavedAccountProfile(gridKey = customGrid.key, gridLabel = customGrid.label, residentName = "Bob Tester"),
        )
        host.savedAccounts.value = host.prefs.loadSavedAccounts()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Open grid dropdown and tap the inline delete icon.
        val _ = composeRule.onNodeWithTag("login_grid_selector").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_delete_grid_${customGrid.key}").performClick()
        composeRule.waitForIdle()

        // Confirmation dialog appears with grid label, exact account count, and erased local data summary; grid is NOT deleted yet.
        val expectedMessage = app.resources.getQuantityString(
            R.plurals.shell_login_confirm_delete_grid_message_with_accounts,
            2,
            customGrid.label,
            2,
        )
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_login_confirm_delete_grid_title))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedMessage).assertIsDisplayed()
        assertTrue(
            "Custom grid must remain until deletion is confirmed",
            host.customGrids.value.any { it.key == customGrid.key },
        )
        assertEquals(2, host.savedAccounts.value.count { it.gridKey == customGrid.key })

        // Tapping Cancel keeps the custom grid and its saved accounts intact.
        val _ = composeRule.onNodeWithTag("login_delete_grid_dismiss").performClick()
        composeRule.waitForIdle()
        assertTrue(host.customGrids.value.any { it.key == customGrid.key })
        assertEquals(2, host.savedAccounts.value.count { it.gridKey == customGrid.key })

        // Re-open, tap delete, and confirm deletion -> grid and saved accounts are removed and active grid resets to Agni.
        val _ = composeRule.onNodeWithTag("login_grid_selector").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_delete_grid_${customGrid.key}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_delete_grid_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(host.customGrids.value.any { it.key == customGrid.key })
        assertEquals(0, host.savedAccounts.value.count { it.gridKey == customGrid.key })
        assertEquals(Grid.AGNI.key, host.prefs.gridKey)
    }

    @Test
    fun loginScreenDeleteCustomGridShowsZeroAccountMessageVariant() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val customGrid = Grid(
            key = "custom-empty-grid",
            label = "Empty Grid",
            loginUrl = "https://empty-grid.example.test:8002/",
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()
        host.savedAccounts.value = emptyList()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_grid_selector").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_delete_grid_${customGrid.key}").performClick()
        composeRule.waitForIdle()

        val expectedMessage = app.getString(
            R.string.shell_login_confirm_delete_grid_message_no_accounts,
            customGrid.label,
        )
        val _ = composeRule.onNodeWithText(expectedMessage).assertIsDisplayed()

        // Clean up by confirming deletion.
        val _ = composeRule.onNodeWithTag("login_delete_grid_confirm").performClick()
        composeRule.waitForIdle()
        assertFalse(host.customGrids.value.any { it.key == customGrid.key })
    }

    @Test
    fun addCustomGridDialogCancelWhileProbingCancelsJobWithoutErrorOrSaving() {
        var dialogOpen by mutableStateOf(true)
        var probeCancelled = false
        var savedGridCount = 0
        val probeGate = CompletableDeferred<Unit>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                if (dialogOpen) {
                    AddCustomGridDialog(
                        initialUri = "https://slow.grid.example:8002/",
                        onDismiss = { dialogOpen = false },
                        onAddGrid = { _, _ ->
                            try {
                                probeGate.await()
                                savedGridCount += 1
                            } catch (e: CancellationException) {
                                probeCancelled = true
                                throw e
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("custom_grid_confirm").performClick()
            advanceManualFrames()

            val _ = composeRule.onNodeWithTag("custom_grid_cancel").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("custom_grid_cancel").performClick()
            advanceManualFrames()

            assertTrue("Expected in-flight probe coroutine to be cancelled on Cancel", probeCancelled)
            assertFalse("Expected dialog to close on Cancel while probing", dialogOpen)
            assertEquals("Cancelled probe must not save the grid", 0, savedGridCount)
            composeRule.onNodeWithTag("custom_grid_error").assertDoesNotExist()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun addCustomGridDialogDisposalWhileProbingCancelsActiveJob() {
        var dialogOpen by mutableStateOf(true)
        var probeCancelled = false
        val probeGate = CompletableDeferred<Unit>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                if (dialogOpen) {
                    AddCustomGridDialog(
                        initialUri = "https://disposed.grid.example:8002/",
                        onDismiss = { dialogOpen = false },
                        onAddGrid = { _, _ ->
                            try {
                                probeGate.await()
                            } catch (e: CancellationException) {
                                probeCancelled = true
                                throw e
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("custom_grid_confirm").performClick()
            advanceManualFrames()

            dialogOpen = false
            advanceManualFrames()

            assertTrue("Expected in-flight probe coroutine to be cancelled on disposal", probeCancelled)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun addCustomGridDialogSwitchesInheritLocalIndicationExposeRoleSwitchToggleAndDisableWhileProbing() {
        var capturedThemeIndication: Any? = null
        var focusEventsObserved = 0
        val spyIndication = object : IndicationNodeFactory {
            override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {
                override fun onAttach() {
                    val _ = coroutineScope.launch {
                        interactionSource.interactions.collect { interaction ->
                            if (interaction is FocusInteraction.Focus) {
                                focusEventsObserved += 1
                            }
                        }
                    }
                }
            }

            override fun equals(other: Any?): Boolean = this === other

            override fun hashCode(): Int = System.identityHashCode(this)
        }

        val noopDiscovery = object : LanGridDiscoveryClient {
            override fun start(
                onGridsChanged: (List<DiscoveredLanGrid>) -> Unit,
                onScanningChanged: (Boolean) -> Unit,
            ) = Unit

            override fun stop() = Unit
        }

        val probeGate = CompletableDeferred<Unit>()
        var submittedCleartext: Boolean? = null
        var submittedInsecureTls: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                capturedThemeIndication = LocalIndication.current
                CompositionLocalProvider(LocalIndication provides spyIndication) {
                    AddCustomGridDialog(
                        initialUri = "http://opensim.example.test:8002/",
                        onDismiss = {},
                        onAddGrid = { _, _ -> },
                        onAddGridWithTransport = { _, _, allowCleartext, allowInsecureTls ->
                            submittedCleartext = allowCleartext
                            submittedInsecureTls = allowInsecureTls
                            probeGate.await()
                        },
                        discoveryClientFactory = { noopDiscovery },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "LinkpointTheme must install LinkpointFocusIndication in LocalIndication",
            capturedThemeIndication is LinkpointFocusIndication,
        )

        val roleSwitchMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        val cleartextSwitch = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch")
        val insecureTlsSwitch = composeRule.onNodeWithTag("custom_grid_allow_insecure_tls_switch")

        for (switchNode in listOf(cleartextSwitch, insecureTlsSwitch)) {
            val _ = switchNode
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertIsOff()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assert(roleSwitchMatcher)
                .assert(isFocusable())

            val focusBefore = focusEventsObserved
            val _ = switchNode.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = switchNode.assertIsFocused()
            assertTrue(
                "ThemedSwitchRow must observe FocusInteraction.Focus via LocalIndication",
                focusEventsObserved > focusBefore,
            )

            val _ = switchNode.performClick()
            composeRule.waitForIdle()
            val _ = switchNode.assertIsOn()
        }

        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("custom_grid_confirm").performClick()
            advanceManualFrames()

            assertEquals(true, submittedCleartext)
            assertEquals(true, submittedInsecureTls)
            val _ = cleartextSwitch.assertIsNotEnabled()
            val _ = insecureTlsSwitch.assertIsNotEnabled()
        } finally {
            probeGate.complete(Unit)
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun customGridThemedSwitchRowsWrapCleanlyAtNarrowFlipPhoneWidth() {
        var cleartext by mutableStateOf(false)
        var insecureTls by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.width(240.dp)) {
                    ThemedSwitchRow(
                        title = stringResource(R.string.custom_grid_allow_cleartext_title),
                        summary = stringResource(R.string.custom_grid_allow_cleartext_detail),
                        checked = cleartext,
                        onCheckedChange = { cleartext = it },
                        modifier = Modifier.testTag("custom_grid_allow_cleartext_switch"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(R.string.custom_grid_allow_insecure_tls_title),
                        summary = stringResource(R.string.custom_grid_allow_insecure_tls_detail),
                        checked = insecureTls,
                        onCheckedChange = { insecureTls = it },
                        modifier = Modifier.testTag("custom_grid_allow_insecure_tls_switch"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        for (tag in listOf("custom_grid_allow_cleartext_switch", "custom_grid_allow_insecure_tls_switch")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$tag width (${bounds.width}) must fit within 240.dp narrow dialog", bounds.width <= 241.dp)
            assertTrue("$tag height (${bounds.height}) must remain >= 48.dp when wrapping", bounds.height >= 48.dp)
        }
    }

    @Test
    fun addCustomGridDialogSwitchesEmitToggleOnAndToggleOffAudioCues() {
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    AddCustomGridDialog(
                        initialUri = "https://grid.example:8002/",
                        onDismiss = {},
                        onAddGrid = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("custom_grid_allow_insecure_tls_switch").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("custom_grid_allow_insecure_tls_switch").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                UiInteractionSound.TOGGLE_ON,
                UiInteractionSound.TOGGLE_OFF,
                UiInteractionSound.TOGGLE_ON,
                UiInteractionSound.TOGGLE_OFF,
            ),
            capturedSounds,
        )
    }

    @Test
    fun loginScreenShowsEditAndDeleteButtonsOnlyForCustomGridsWithMinimumTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val customGrid = Grid(
            key = "custom-wolf-grid",
            label = "Wolf Territories",
            loginUrl = "https://grid.wolfterritories.example:8002/",
            splashUrl = "https://wolfterritories.example/welcome",
            helpUrl = "https://wolfterritories.example/support",
            allowCleartextCaps = true,
            allowInsecureTls = false,
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_edit_grid_${customGrid.key}")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("login_delete_grid_${customGrid.key}")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Preset grids must remain immutable with no edit or delete controls.
        composeRule.onNodeWithTag("login_edit_grid_${Grid.AGNI.key}").assertDoesNotExist()
        composeRule.onNodeWithTag("login_delete_grid_${Grid.AGNI.key}").assertDoesNotExist()
        composeRule.onNodeWithTag("login_edit_grid_${Grid.ADITI.key}").assertDoesNotExist()
        composeRule.onNodeWithTag("login_delete_grid_${Grid.ADITI.key}").assertDoesNotExist()

        // Tapping edit opens the Edit Custom Grid dialog pre-populated with saved values.
        val _ = composeRule.onNodeWithTag("login_edit_grid_${customGrid.key}").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(app.getString(R.string.custom_grid_edit_title)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("custom_grid_uri_input")
            .assertTextContains(customGrid.loginUrl)
        val _ = composeRule.onNodeWithTag("custom_grid_label_input")
            .assertTextContains(customGrid.label)
        val _ = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch").assertIsOn()
        val _ = composeRule.onNodeWithTag("custom_grid_allow_insecure_tls_switch").assertIsOff()
        composeRule.onNodeWithTag("custom_grid_scan_qr_button").assertDoesNotExist()
        composeRule.onNodeWithTag("custom_grid_nearby_section").assertDoesNotExist()
    }

    @Test
    fun editCustomGridDialogRefreshesMetadataPreviewAndShowsInlineErrorsAndCacheNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dialogOpen by mutableStateOf(true)
        var refreshShouldFail = false
        val savedGrid = Grid(
            key = "custom-edit-preview",
            label = "Wolf Territories",
            loginUrl = "https://grid.wolfterritories.example:8002/",
            splashUrl = "https://wolfterritories.example/welcome-v1",
            destinationsUrl = "https://wolfterritories.example/destinations-v1",
            registerUrl = "https://wolfterritories.example/register-v1",
            passwordUrl = "https://wolfterritories.example/password-v1",
            helpUrl = "https://wolfterritories.example/help-v1",
            allowCleartextCaps = false,
            allowInsecureTls = true,
        )
        var savedCalls = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                if (dialogOpen) {
                    AddCustomGridDialog(
                        editingGrid = savedGrid,
                        onDismiss = { dialogOpen = false },
                        onAddGrid = { _, _ -> },
                        onSaveEditedGrid = { _, _, _, _, _ ->
                            savedCalls += 1
                            dialogOpen = false
                        },
                        onRefreshGridInfo = { key, rawUri, nickname, cleartext, insecureTls ->
                            if (refreshShouldFail) {
                                throw IllegalStateException("Could not reach /get_grid_info")
                            }
                            savedGrid.copy(
                                key = key,
                                label = nickname.ifBlank { savedGrid.label },
                                loginUrl = rawUri,
                                splashUrl = "https://wolfterritories.example/welcome-v2",
                                destinationsUrl = "https://wolfterritories.example/destinations-v2",
                                registerUrl = "https://wolfterritories.example/register-v2",
                                passwordUrl = "https://wolfterritories.example/password-v2",
                                helpUrl = "https://wolfterritories.example/help-v2",
                                allowCleartextCaps = cleartext,
                                allowInsecureTls = insecureTls,
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Initial metadata preview and intact note are displayed.
        val _ = composeRule.onNodeWithTag("custom_grid_info_splash")
            .performScrollTo()
            .assertTextContains("https://wolfterritories.example/welcome-v1")
        val _ = composeRule.onNodeWithTag("custom_grid_info_help")
            .performScrollTo()
            .assertTextContains("https://wolfterritories.example/help-v1")
        val _ = composeRule.onNodeWithTag("custom_grid_accounts_intact_note")
            .performScrollTo()
            .assertIsDisplayed()

        // Tapping Refresh Grid Info updates resolved metadata in place without closing the dialog.
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Dialog should remain open after refresh", dialogOpen)
        val _ = composeRule.onNodeWithTag("custom_grid_info_splash")
            .performScrollTo()
            .assertTextContains("https://wolfterritories.example/welcome-v2")
        val _ = composeRule.onNodeWithTag("custom_grid_info_destinations")
            .performScrollTo()
            .assertTextContains("https://wolfterritories.example/destinations-v2")
        val _ = composeRule.onNodeWithTag("custom_grid_info_register")
            .performScrollTo()
            .assertTextContains("https://wolfterritories.example/register-v2")
        val _ = composeRule.onNodeWithTag("custom_grid_info_password")
            .performScrollTo()
            .assertTextContains("https://wolfterritories.example/password-v2")
        val _ = composeRule.onNodeWithTag("custom_grid_info_help")
            .performScrollTo()
            .assertTextContains("https://wolfterritories.example/help-v2")
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_status")
            .performScrollTo()
            .assertIsDisplayed()

        // Unreachable /get_grid_info shows an inline error without closing the dialog.
        refreshShouldFail = true
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue("Dialog should remain open on refresh error", dialogOpen)
        val _ = composeRule.onNodeWithTag("custom_grid_error", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Cleartext http:// URI without allowCleartextCaps shows inline error and does not save.
        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performScrollTo()
            .performTextReplacement("http://grid.wolfterritories.example:9000/")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("custom_grid_cache_namespace_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.custom_grid_cache_namespace_notice))
        val _ = composeRule.onNodeWithTag("custom_grid_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue("Dialog should remain open on cleartext validation error", dialogOpen)
        assertEquals(0, savedCalls)
        val _ = composeRule.onNodeWithTag("custom_grid_error", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Enabling allowCleartextCaps allows saving the edited grid.
        val _ = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("custom_grid_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(1, savedCalls)
        assertFalse("Dialog should close after successful save", dialogOpen)
    }

    @Test
    fun loginScreenDisablesGridEditAndDeleteAndDismissesEditDialogDuringAutoReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val customGrid = Grid(
            key = "custom-reconnect-lock-grid",
            label = "Reconnect Lock Grid",
            loginUrl = "https://reconnect-lock.example:8002/",
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()

        val controllerField = ViewerHost::class.java.getDeclaredField("autoReconnectController")
        controllerField.isAccessible = true
        val controller = controllerField.get(host) as AutoReconnectController

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Open Edit Custom Grid dialog while disconnected.
        val _ = composeRule.onNodeWithTag("login_edit_grid_${customGrid.key}")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(app.getString(R.string.custom_grid_edit_title)).assertIsDisplayed()

        // Start auto-reconnect backoff; dialog must dismiss and edit/delete buttons must disable.
        controller.start(
            shouldContinue = { true },
            attemptReconnect = { ReconnectAttemptResult.RETRY },
        )
        try {
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.autoReconnectState.value.isActive
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(app.getString(R.string.custom_grid_edit_title)).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("login_edit_grid_${customGrid.key}").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("login_delete_grid_${customGrid.key}").assertIsNotEnabled()
        } finally {
            controller.cancel()
        }
    }

    @Test
    fun addCustomGridDialogPreSaveLookupRendersMetadataAutoFillsBlankLabelAndInvalidatesOnUriEdit() {
        var dialogOpen by mutableStateOf(true)
        var addCalls = 0
        var probeCalls = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                if (dialogOpen) {
                    AddCustomGridDialog(
                        initialUri = "https://grid.kitely.example:8002/",
                        onDismiss = { dialogOpen = false },
                        onAddGrid = { _, _ -> addCalls += 1 },
                        onProbeGridInfo = { rawUri, _, _, _ ->
                            probeCalls += 1
                            ProbedGridInfo(
                                gridNick = "kitely",
                                gridName = "Kitely",
                                loginUrl = rawUri,
                                splashUrl = "https://www.kitely.example/welcome",
                                registerUrl = "https://www.kitely.example/register",
                                helpUrl = "https://www.kitely.example/help",
                                passwordUrl = "https://www.kitely.example/reset-password",
                                economyUrl = "https://www.kitely.example/market",
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // URI + Fetch Grid Info appear before Grid Name and transport toggles, and host-fallback helper text is shown.
        val uriBounds = composeRule.onNodeWithTag("custom_grid_uri_input").assertIsDisplayed().getUnclippedBoundsInRoot()
        val fetchBounds = composeRule.onNodeWithTag("custom_grid_refresh_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val labelBounds = composeRule.onNodeWithTag("custom_grid_label_input").assertIsDisplayed().getUnclippedBoundsInRoot()
        val cleartextBounds = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("URI input must appear above Grid Name", uriBounds.top < labelBounds.top)
        assertTrue("Fetch Grid Info must appear above Grid Name", fetchBounds.top < labelBounds.top)
        assertTrue("Grid Name must appear above transport toggles", labelBounds.top < cleartextBounds.top)
        val _ = composeRule.onNodeWithTag("custom_grid_label_helper", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("/get_grid_info", substring = true)
            .assertTextContains("host name", substring = true, ignoreCase = true)
        composeRule.onNodeWithTag("custom_grid_resolved_info_card").assertDoesNotExist()

        // Tapping Fetch Grid Info probes without saving, displays status + metadata card, and auto-fills blank label.
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, probeCalls)
        assertEquals(0, addCalls)
        assertTrue("Dialog must remain open after pre-save lookup", dialogOpen)
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_status").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("custom_grid_resolved_info_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("custom_grid_info_nick").assertTextContains("kitely")
        val _ = composeRule.onNodeWithTag("custom_grid_info_splash").assertTextContains("https://www.kitely.example/welcome")
        val _ = composeRule.onNodeWithTag("custom_grid_info_register").assertTextContains("https://www.kitely.example/register")
        val _ = composeRule.onNodeWithTag("custom_grid_info_help").assertTextContains("https://www.kitely.example/help")
        val _ = composeRule.onNodeWithTag("custom_grid_info_password").assertTextContains("https://www.kitely.example/reset-password")
        val _ = composeRule.onNodeWithTag("custom_grid_info_economy").assertTextContains("https://www.kitely.example/market")
        val _ = composeRule.onNodeWithTag("custom_grid_label_input").assertTextContains("Kitely")

        // Editing Login URI clears stale status banner and resolved metadata preview.
        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performTextReplacement("https://grid.other.example:8002/")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_grid_refresh_status").assertDoesNotExist()
        composeRule.onNodeWithTag("custom_grid_resolved_info_card").assertDoesNotExist()
    }

    @Test
    fun addCustomGridDialogPreSaveLookupPreservesManualLabelAndHandlesFailureAndCleartextGating() {
        var dialogOpen by mutableStateOf(true)
        var probeShouldFail = false
        var lastProbeCleartext: Boolean? = null
        var probeCalls = 0
        var savedLabel: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                if (dialogOpen) {
                    AddCustomGridDialog(
                        initialUri = "https://grid.manual.example:8002/",
                        initialLabel = "My Custom Label",
                        onDismiss = { dialogOpen = false },
                        onAddGrid = { _, nickname ->
                            savedLabel = nickname
                            dialogOpen = false
                        },
                        onProbeGridInfo = { rawUri, allowCleartext, _, _ ->
                            probeCalls += 1
                            lastProbeCleartext = allowCleartext
                            if (probeShouldFail) {
                                throw IllegalStateException("Could not reach /get_grid_info")
                            }
                            ProbedGridInfo(
                                gridNick = "manualnick",
                                gridName = "Server Grid Name",
                                loginUrl = rawUri,
                                splashUrl = "https://manual.example/welcome",
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Manual label must be preserved when Fetch Grid Info succeeds.
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, probeCalls)
        val _ = composeRule.onNodeWithTag("custom_grid_label_input").assertTextContains("My Custom Label")

        // Unreachable /get_grid_info shows inline error and keeps dialog open.
        probeShouldFail = true
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Dialog must stay open on probe error", dialogOpen)
        val _ = composeRule.onNodeWithTag("custom_grid_error", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("custom_grid_resolved_info_card").assertDoesNotExist()

        // Cleartext http:// URI without opt-in is blocked before invoking onProbeGridInfo.
        probeShouldFail = false
        composeRule.onNodeWithTag("custom_grid_uri_input")
            .performTextReplacement("http://opensim.remote.example:8002/")
        composeRule.waitForIdle()
        val callsBeforeCleartext = probeCalls
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Cleartext HTTP probe must be blocked until opt-in is enabled", callsBeforeCleartext, probeCalls)
        val _ = composeRule.onNodeWithTag("custom_grid_error", useUnmergedTree = true).assertIsDisplayed()

        // Enabling allowCleartextCaps allows Fetch Grid Info to proceed with allowCleartext=true.
        val _ = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("custom_grid_refresh_button").performClick()
        composeRule.waitForIdle()
        assertEquals(callsBeforeCleartext + 1, probeCalls)
        assertEquals(true, lastProbeCleartext)
        val _ = composeRule.onNodeWithTag("custom_grid_resolved_info_card").assertIsDisplayed()

        // User can still save after pre-save lookup.
        val _ = composeRule.onNodeWithTag("custom_grid_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals("My Custom Label", savedLabel)
        assertFalse("Dialog should close after saving", dialogOpen)
    }
}
