package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ResidentStoreGroup
import app.linkpoint.viewer.data.ViewerDataHostBridge
import app.linkpoint.viewer.data.ViewerDataStringResourceProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
}
