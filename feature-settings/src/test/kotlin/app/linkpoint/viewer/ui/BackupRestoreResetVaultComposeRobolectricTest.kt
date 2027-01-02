package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ResidentStoreGroup
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.ViewerDataHostBridge
import app.linkpoint.viewer.data.ViewerDataStringResourceProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog
import java.util.UUID
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
class BackupRestoreResetVaultComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUpBridge() {
        ViewerDataHostBridge.install(
            stringProvider = ViewerDataStringResourceProvider {
                FeatureSettingsR.string.settings_backup_panel_title
            },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createTestHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("vault_compose_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        return ViewerHost(app, prefs).also { createdHosts += it }
    }

    @Test
    fun autoBackupResidentStoresToggleDefaultsOffAndPersistsOptIn() {
        val host = createTestHost()

        composeRule.setContent {
            MaterialTheme {
                BackupRestoreResetSection(
                    host = host,
                    accentColor = MaterialTheme.colorScheme.primary,
                )
            }
        }

        val storesToggle = composeRule.onNodeWithTag("settings_backup_auto_backup_stores_toggle")
        val _ = storesToggle.assertIsDisplayed()
        val _ = storesToggle.assertIsOff()
        assertFalse(host.autoBackupResidentStoresEnabled.value)
        assertFalse(host.prefs.autoBackupResidentStoresEnabled)

        val _ = storesToggle.performClick()
        composeRule.waitForIdle()
        val _ = storesToggle.assertIsOn()
        assertTrue(host.autoBackupResidentStoresEnabled.value)
        assertTrue(host.prefs.autoBackupResidentStoresEnabled)
    }

    @Test
    fun exportVaultSheetShowsResidentStoreGroupsAndEnforcesPassphraseValidation() {
        val host = createTestHost()

        composeRule.setContent {
            MaterialTheme {
                BackupRestoreResetSection(
                    host = host,
                    accentColor = MaterialTheme.colorScheme.primary,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_backup_export_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_backup_export_sheet").assertIsDisplayed()
        for (group in ResidentStoreGroup.entries) {
            val _ = composeRule.onNodeWithTag("settings_backup_export_store_${group.wireKey}")
                .performScrollTo()
                .assertIsDisplayed()
        }

        // Expand collapsible Viewer Settings summary to verify category selection.
        val _ = composeRule.onNodeWithTag("settings_backup_export_settings_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_backup_export_cat_appearance_ui")
            .performScrollTo()
            .assertIsDisplayed()

        // Confirm button starts disabled until passphrase >= 8 chars and matches confirmation.
        val confirmButton = composeRule.onNodeWithTag("settings_backup_export_confirm_button")
        val _ = confirmButton.performScrollTo().assertIsNotEnabled()

        val passField = composeRule.onNodeWithTag("settings_backup_export_passphrase_input")
        val confirmField = composeRule.onNodeWithTag("settings_backup_export_confirm_passphrase_input")

        // Enter valid >= 8 char passphrase, but mismatched confirmation -> still disabled.
        passField.performScrollTo().performTextInput("correct-horse-99")
        confirmField.performScrollTo().performTextInput("mismatch-99")
        composeRule.waitForIdle()
        val _ = confirmButton.performScrollTo().assertIsNotEnabled()

        // Deselecting all resident stores + clearing passphrase would allow plaintext JSON;
        // verify Select None button works cleanly.
        val _ = composeRule.onNodeWithTag("settings_backup_export_stores_select_none")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        // Passphrase is still non-empty and mismatched, so button remains disabled.
        val _ = confirmButton.performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun exportVaultSheetKeepsPasswordKeyboardOptionsAcrossVisibilityToggleAndHandlesImeActions() {
        val exportedPassphrases = mutableListOf<String>()
        var plaintextExportCount = 0

        composeRule.setContent {
            MaterialTheme {
                ExportResidentVaultSheet(
                    snapshotCounts = mapOf(SettingsCategory.APPEARANCE_UI to 3),
                    storeGroupBytes = mapOf(ResidentStoreGroup.CHAT_SOCIAL to 128L),
                    selectedCategories = setOf(SettingsCategory.APPEARANCE_UI),
                    onSelectedCategoriesChange = {},
                    selectedStoreGroups = setOf(ResidentStoreGroup.CHAT_SOCIAL),
                    onSelectedStoreGroupsChange = {},
                    buttonShape = RoundedCornerShape(12.dp),
                    onDismiss = {},
                    onExportVault = { _, _, chars ->
                        exportedPassphrases += chars.concatToString()
                    },
                    onExportPlaintextJson = { plaintextExportCount += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        val passTag = "settings_backup_export_passphrase_input"
        val confirmTag = "settings_backup_export_confirm_passphrase_input"
        val visibilityTag = "settings_backup_export_passphrase_visibility_button"

        // Masked state: both fields keep password keyboard type, autocorrect disabled, and expected IME actions.
        val _ = composeRule.onNodeWithTag(passTag)
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        assertPasswordEditorInfo(
            editorInfo = focusDialogFieldAndCaptureEditorInfo(passTag),
            expectedImeAction = EditorInfo.IME_ACTION_NEXT,
        )

        val _ = composeRule.onNodeWithTag(confirmTag)
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        assertPasswordEditorInfo(
            editorInfo = focusDialogFieldAndCaptureEditorInfo(confirmTag),
            expectedImeAction = EditorInfo.IME_ACTION_DONE,
        )

        // Toggle visibility on and verify password keyboard options stay active on both fields.
        val _ = composeRule.onNodeWithTag(visibilityTag)
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertPasswordEditorInfo(
            editorInfo = focusDialogFieldAndCaptureEditorInfo(passTag),
            expectedImeAction = EditorInfo.IME_ACTION_NEXT,
        )
        assertPasswordEditorInfo(
            editorInfo = focusDialogFieldAndCaptureEditorInfo(confirmTag),
            expectedImeAction = EditorInfo.IME_ACTION_DONE,
        )

        // IME Next on passphrase field moves focus to confirm passphrase field.
        val passNode = composeRule.onNodeWithTag(passTag)
        val confirmNode = composeRule.onNodeWithTag(confirmTag)
        passNode.performScrollTo().performTextInput("correct-horse-99")
        passNode.performImeAction()
        composeRule.waitForIdle()
        val _ = confirmNode.assertIsFocused()

        // IME Done on confirm field with mismatched passphrase does not export and clears focus.
        confirmNode.performScrollTo().performTextInput("mismatch-99")
        confirmNode.performImeAction()
        composeRule.waitForIdle()
        assertTrue(exportedPassphrases.isEmpty())
        assertEquals(0, plaintextExportCount)
        val _ = confirmNode.assertIsNotFocused()

        // IME Done on confirm field when canConfirm is true triggers vault export.
        confirmNode.performScrollTo().performTextClearance()
        confirmNode.performTextInput("correct-horse-99")
        confirmNode.performImeAction()
        composeRule.waitForIdle()
        assertEquals(listOf("correct-horse-99"), exportedPassphrases)
        assertEquals(0, plaintextExportCount)
    }

    @Test
    fun unlockVaultSheetKeepsPasswordKeyboardOptionsAcrossVisibilityToggleAndHandlesImeDone() {
        var unlocking by mutableStateOf(false)
        val unlockedPassphrases = mutableListOf<String>()

        composeRule.setContent {
            MaterialTheme {
                UnlockResidentVaultSheet(
                    unlockError = null,
                    unlocking = unlocking,
                    buttonShape = RoundedCornerShape(12.dp),
                    onDismiss = {},
                    onUnlock = { chars ->
                        unlockedPassphrases += chars.concatToString()
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val passTag = "settings_backup_restore_passphrase_input"
        val visibilityTag = "settings_backup_restore_passphrase_visibility_button"

        // Masked state: password keyboard type, autocorrect disabled, and IME Done.
        val passNode = composeRule.onNodeWithTag(passTag)
        val _ = passNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        assertPasswordEditorInfo(
            editorInfo = focusDialogFieldAndCaptureEditorInfo(passTag),
            expectedImeAction = EditorInfo.IME_ACTION_DONE,
        )

        // Revealed state: password keyboard type and disabled autocorrect remain active.
        val _ = composeRule.onNodeWithTag(visibilityTag).performClick()
        composeRule.waitForIdle()
        assertPasswordEditorInfo(
            editorInfo = focusDialogFieldAndCaptureEditorInfo(passTag),
            expectedImeAction = EditorInfo.IME_ACTION_DONE,
        )

        // IME Done when passphrase is empty must not unlock and clears focus.
        passNode.performImeAction()
        composeRule.waitForIdle()
        assertTrue(unlockedPassphrases.isEmpty())
        val _ = passNode.assertIsNotFocused()

        // IME Done when passphrase is non-empty and not unlocking invokes onUnlock.
        passNode.performTextInput("vault-secret-42")
        passNode.performImeAction()
        composeRule.waitForIdle()
        assertEquals(listOf("vault-secret-42"), unlockedPassphrases)

        // When unlocking is true, input is disabled and no additional unlock can fire.
        unlocking = true
        composeRule.waitForIdle()
        val _ = passNode.assertIsNotEnabled()
        assertEquals(1, unlockedPassphrases.size)
    }

    private fun focusDialogFieldAndCaptureEditorInfo(tag: String): EditorInfo {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node.performScrollTo()
        val _ = node.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = node.assertIsFocused()

        val dialogDecorView = checkNotNull(ShadowDialog.getLatestDialog()?.window?.decorView) {
            "Expected active bottom sheet Dialog decorView for '$tag'"
        }
        val editorInfo = EditorInfo()
        val connection = findInputConnection(dialogDecorView, editorInfo)
        assertNotNull("Expected non-null InputConnection for focused field '$tag'", connection)
        return editorInfo
    }

    private fun findInputConnection(view: View, outAttrs: EditorInfo): android.view.inputmethod.InputConnection? {
        val direct = view.onCreateInputConnection(outAttrs)
        if (direct != null) return direct
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                val found = findInputConnection(view.getChildAt(index), outAttrs)
                if (found != null) return found
            }
        }
        return null
    }

    private fun assertPasswordEditorInfo(editorInfo: EditorInfo, expectedImeAction: Int) {
        val inputClass = editorInfo.inputType and InputType.TYPE_MASK_CLASS
        val variation = editorInfo.inputType and InputType.TYPE_MASK_VARIATION
        val flags = editorInfo.inputType and InputType.TYPE_MASK_FLAGS
        assertEquals(InputType.TYPE_CLASS_TEXT, inputClass)
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, variation)
        assertTrue(
            "Expected autocorrect flag to be disabled on password field, inputType=${editorInfo.inputType}",
            (flags and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT) == 0,
        )
        assertEquals(expectedImeAction, editorInfo.imeOptions and EditorInfo.IME_MASK_ACTION)
    }
}
