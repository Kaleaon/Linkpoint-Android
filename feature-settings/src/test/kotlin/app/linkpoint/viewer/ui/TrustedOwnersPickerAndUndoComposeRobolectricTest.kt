package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.settings.R as FeatureSettingsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Robolectric Compose tests verifying:
 * - RLVa trusted owner resident picker suggestions, duplicate exclusion, and fallback UUID validation
 * - Reactive display-name resolution (and loading placeholder) for RLVa and Lovense trusted owners
 * - Undo snackbar restoration for both RLVa and Lovense trusted owner removals
 */
@RunWith(RobolectricTestRunner::class)
class TrustedOwnersPickerAndUndoComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun rlvaPickerSelectsResidentSuggestionExcludesAlreadyTrustedAndValidatesFallbackUuid() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_picker_suggestions_prefs")
        host.setRlvaEnabled(true)
        host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)

        val friendId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val nearbyId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val dirId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val alreadyTrustedId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val fallbackUuid = UUID.fromString("55555555-5555-4555-8555-555555555555")

        val _ = host.addRlvaTrustedOwner(alreadyTrustedId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(id = friendId, name = "Elena Vance", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = alreadyTrustedId, name = "Already Trusted", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(id = nearbyId, name = "Marcus Cole", x = 128, y = 128, z = 25, distance = 5.0),
            ),
        )
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                people = listOf(
                    DirPeopleResult(agentId = dirId, firstName = "Nova", lastName = "Sterling", online = true),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
                val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
                val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
                val state = rememberSettingsScreenState(lovenseConfig)
                val buttonShape = SettingsThemeStyle.buttonShape(LocalLinkpointLayout.current)
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SettingsAdvancedRlvaPanel(
                        host = host,
                        state = state,
                        rlvaEnabled = rlvaEnabled,
                        rlvaRestrictions = rlvaRestrictions,
                        advancedSubtitle = "Active",
                        accentColor = MaterialTheme.colorScheme.primary,
                        buttonShape = buttonShape,
                        collapsible = false,
                        expanded = true,
                        onToggleExpanded = {},
                        collapseToggleTestTag = "test_rlva_header",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Already-trusted resident is excluded from suggestions; nearby and friend suggestions appear.
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_suggestion_$alreadyTrustedId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_suggestion_$nearbyId")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_suggestion_$friendId")
            .performScrollTo()
            .assertIsDisplayed()

        // Filtering by directory resident name surfaces directory suggestion and tapping adds them.
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input")
            .performScrollTo()
            .performTextInput("Nova")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_suggestion_$dirId")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertTrue("Selected directory resident must be added", dirId in host.rlvaTrustedOwners.value)
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_suggestion_$dirId").assertDoesNotExist()

        // Malformed UUID and NULL_UUID are rejected with validation error.
        val invalidError = app.getString(FeatureSettingsR.string.settings_rlva_trusted_owner_invalid)
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input")
            .performScrollTo()
            .performTextInput("not-a-uuid")
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_add")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(invalidError).assertIsDisplayed()

        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").performTextClearance()
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").performTextInput(Messages.NULL_UUID.toString())
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_add").performClick()
        composeRule.waitForIdle()
        assertFalse("NULL_UUID must be rejected", Messages.NULL_UUID in host.rlvaTrustedOwners.value)
        val _ = composeRule.onNodeWithText(invalidError).assertIsDisplayed()

        // Valid fallback UUID is accepted via input + Add button.
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").performTextClearance()
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").performTextInput(fallbackUuid.toString())
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_add").performClick()
        composeRule.waitForIdle()
        assertTrue("Valid fallback UUID must be added", fallbackUuid in host.rlvaTrustedOwners.value)
    }

    @Test
    fun rlvaSavedOwnersResolveDisplayNamesReactivelyAndUndoRemovalRestoresOwner() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_names_and_undo_prefs")
        host.setRlvaEnabled(true)
        host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)

        val ownerId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val _ = host.addRlvaTrustedOwner(ownerId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val snackbarHostState = remember { SnackbarHostState() }
                val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
                val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
                val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
                val state = rememberSettingsScreenState(lovenseConfig)
                val buttonShape = SettingsThemeStyle.buttonShape(LocalLinkpointLayout.current)
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            SettingsAdvancedRlvaPanel(
                                host = host,
                                state = state,
                                rlvaEnabled = rlvaEnabled,
                                rlvaRestrictions = rlvaRestrictions,
                                advancedSubtitle = "Active",
                                accentColor = MaterialTheme.colorScheme.primary,
                                buttonShape = buttonShape,
                                collapsible = false,
                                expanded = true,
                                onToggleExpanded = {},
                                collapseToggleTestTag = "test_rlva_header",
                            )
                        }
                        LinkpointSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Before avatar name reply arrives, shows localized loading placeholder instead of raw UUID.
        val loadingPlaceholder = app.getString(UiComponentsR.string.social_resident_loading)
        val _ = composeRule.onNodeWithText(loadingPlaceholder).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(ownerId.toString()).assertDoesNotExist()

        // When knownNames updates, the saved row updates reactively to the resident's display name.
        setSessionFlow(host.session, "_knownNames", mapOf(ownerId to "Aria Montgomery"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Aria Montgomery").performScrollTo().assertIsDisplayed()

        // Removing the owner removes them immediately and shows an undo snackbar.
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_remove_$ownerId")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertFalse("Owner must be removed immediately", ownerId in host.rlvaTrustedOwners.value)

        val expectedUndoMsg = app.getString(
            FeatureSettingsR.string.settings_rlva_trusted_owner_removed_snackbar,
            "Aria Montgomery",
        )
        val _ = composeRule.onNodeWithText(expectedUndoMsg).assertIsDisplayed()

        // Tapping Undo restores the RLVa trusted owner.
        val _ = composeRule.onNodeWithTag("undo_snackbar_action").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Undo must restore RLVa trusted owner", ownerId in host.rlvaTrustedOwners.value)
        val _ = composeRule.onNodeWithText("Aria Montgomery").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun lovenseSavedOwnersResolveDisplayNamesReactivelyAndUndoRevokeRestoresTrust() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("lovense_names_and_undo_prefs")
        host.setLovenseEnabled(true)

        val ownerId = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        assertTrue(host.addLovenseTrustedOwner(ownerId))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val snackbarHostState = remember { SnackbarHostState() }
                val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
                val lovenseStatus by host.lovenseStatus.collectAsStateWithLifecycle()
                val state = rememberSettingsScreenState(lovenseConfig)
                val buttonShape = SettingsThemeStyle.buttonShape(LocalLinkpointLayout.current)
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            SettingsLovensePanel(
                                host = host,
                                state = state,
                                lovenseConfig = lovenseConfig,
                                lovenseStatus = lovenseStatus,
                                lovenseSubtitle = "Enabled",
                                accentColor = MaterialTheme.colorScheme.primary,
                                buttonShape = buttonShape,
                                collapsible = false,
                                expanded = true,
                                onToggleExpanded = {},
                                collapseToggleTestTag = "test_lovense_header",
                            )
                        }
                        LinkpointSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Before avatar name reply arrives, shows localized loading placeholder instead of truncated UUID.
        val loadingPlaceholder = app.getString(UiComponentsR.string.social_resident_loading)
        val _ = composeRule.onNodeWithText(loadingPlaceholder).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(ownerId.toString().take(13)).assertDoesNotExist()

        // Reactive knownNames update displays the resolved resident name.
        setSessionFlow(host.session, "_knownNames", mapOf(ownerId to "Kira Solis"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Kira Solis").performScrollTo().assertIsDisplayed()

        // Revoking removes the owner immediately and shows an undo snackbar.
        val _ = composeRule.onNodeWithTag("settings_lovense_trusted_owner_revoke_$ownerId")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertFalse("Owner must be revoked immediately", ownerId in host.lovenseConfig.value.trustedOwners)

        val expectedUndoMsg = app.getString(
            FeatureSettingsR.string.settings_lovense_trusted_owner_removed_snackbar,
            "Kira Solis",
        )
        val _ = composeRule.onNodeWithText(expectedUndoMsg).assertIsDisplayed()

        // Tapping Undo restores permanent trust on ViewerHost and Prefs.
        val _ = composeRule.onNodeWithTag("undo_snackbar_action").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Undo must restore Lovense trusted owner", ownerId in host.lovenseConfig.value.trustedOwners)
        assertTrue("Undo must persist Lovense trusted owner", ownerId in host.prefs.loadLovenseConfig().trustedOwners)
    }

    @Test
    fun rlvaTrustedOwnerInputRetainsFocusAndTextAcrossRowAndColumnSwap() {
        val host = createHost("rlva_focus_retention_prefs")
        host.setRlvaEnabled(true)
        host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
        var panelWidthDp by mutableStateOf(560.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
                val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
                val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
                val state = rememberSettingsScreenState(lovenseConfig)
                val buttonShape = SettingsThemeStyle.buttonShape(LocalLinkpointLayout.current)
                Box(modifier = Modifier.width(panelWidthDp)) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        SettingsAdvancedRlvaPanel(
                            host = host,
                            state = state,
                            rlvaEnabled = rlvaEnabled,
                            rlvaRestrictions = rlvaRestrictions,
                            advancedSubtitle = "Active",
                            accentColor = MaterialTheme.colorScheme.primary,
                            buttonShape = buttonShape,
                            collapsible = false,
                            expanded = true,
                            onToggleExpanded = {},
                            collapseToggleTestTag = "test_rlva_header",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_input")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("settings_rlva_trusted_owner_input")
            .performTextInput("11111111-1111")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").assertTextContains("11111111-1111")

        // Wide Row -> compact stacked Column
        composeRule.runOnUiThread { panelWidthDp = 280.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").assertTextContains("11111111-1111")

        // Compact stacked Column -> wide Row
        composeRule.runOnUiThread { panelWidthDp = 560.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("settings_rlva_trusted_owner_input").assertTextContains("11111111-1111")
    }
}
