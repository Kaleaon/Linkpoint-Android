package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AvatarHealthCharacterTestComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun avatarHealthSheetRendersCharacterTestControlsWith48dpTargetsAndDisabledOfflineState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthSheet(
                    host = app.host,
                    onResetSkeleton = {},
                    onClose = {},
                )
            }
        }

        val card = composeRule.onNodeWithTag("avatar_health_character_test_card")
        val _ = card.performScrollTo()
        val _ = card.assertIsDisplayed()

        val maleButton = composeRule.onNodeWithTag("avatar_health_character_test_male")
        val femaleButton = composeRule.onNodeWithTag("avatar_health_character_test_female")
        val _ = maleButton.assertHeightIsAtLeast(48.dp)
        val _ = femaleButton.assertHeightIsAtLeast(48.dp)

        // TestLinkpointApp starts offline, so Character Test buttons must be disabled with an offline hint
        val _ = maleButton.assertIsNotEnabled()
        val _ = femaleButton.assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("avatar_health_character_test_hint")
            .assertIsDisplayed()
            .assertTextContains("Connect", substring = true, ignoreCase = true)
    }

    @Test
    fun characterTestCardDisablesActionsWhenBlockedAndInvokesRequestedGenderWhenEnabled() {
        var requestedGender: CharacterTestGender? = null
        var isEnabled by mutableStateOf(false)
        var hint by mutableStateOf<String?>("Exit Try-On before running Character Test.")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthCharacterTestCard(
                    enabled = isEnabled,
                    disabledHint = hint,
                    onRequestCharacterTest = { requestedGender = it },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("avatar_health_character_test_male").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("avatar_health_character_test_female").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("avatar_health_character_test_hint")
            .assertTextContains("Try-On", substring = true, ignoreCase = true)

        composeRule.runOnIdle {
            isEnabled = true
            hint = null
        }

        val _ = composeRule.onNodeWithTag("avatar_health_character_test_male").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("avatar_health_character_test_female").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("avatar_health_character_test_female").performClick()
        assertEquals(CharacterTestGender.FEMALE, requestedGender)

        val _ = composeRule.onNodeWithTag("avatar_health_character_test_male").performClick()
        assertEquals(CharacterTestGender.MALE, requestedGender)
    }

    @Test
    fun characterTestConfirmDialogDefaultsBackupOnAllowsToggleCancelAndConfirm() {
        var saveBackup by mutableStateOf(true)
        var dismissed = false
        var confirmed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthCharacterTestConfirmDialog(
                    gender = CharacterTestGender.FEMALE,
                    saveBackupFirst = saveBackup,
                    onSaveBackupChanged = { saveBackup = it },
                    onDismiss = { dismissed = true },
                    onConfirm = { confirmed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("avatar_health_character_test_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Reset to Default Female Avatar?").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Current Outfit Folder", substring = true).assertIsDisplayed()

        val backupToggle = composeRule.onNodeWithTag("avatar_health_character_test_backup_toggle")
        val _ = backupToggle.assertIsOn()
        val _ = backupToggle.performClick()
        val _ = backupToggle.assertIsOff()
        assertFalse("Expected tapping backup toggle to turn backup off", saveBackup)

        val _ = composeRule.onNodeWithTag("avatar_health_character_test_cancel")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue("Expected cancel button to dismiss dialog", dismissed)
        assertFalse("Cancel must not confirm Character Test", confirmed)

        val _ = composeRule.onNodeWithTag("avatar_health_character_test_confirm")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue("Expected confirm button to trigger Character Test", confirmed)
    }
}
