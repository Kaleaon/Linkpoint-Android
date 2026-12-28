package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SoundUiSoundsTabRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun uiSoundsTabControlsMoneyThresholdFilterValidationMuteAndReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setAudio {
            it.copy(
                uiSoundsOn = true,
                mutedUiSoundEffects = emptySet(),
                customUiSoundUuids = emptyMap(),
                moneyChangeSoundThreshold = 10,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Switch from Mixer to UI Sounds tab
        val _ = composeRule.onNodeWithTag("sound_screen_tab_ui_sounds").performClick()
        composeRule.waitForIdle()

        // Verify L$ payment sound threshold card and stepper
        val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_value").assertTextContains("10", substring = true)

        val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_increase").performClick()
        composeRule.waitForIdle()
        assertEquals(11, app.host.audioSettings.value.moneyChangeSoundThreshold)

        val _ = composeRule.onNodeWithTag("sound_ui_money_threshold_decrease").performClick()
        composeRule.waitForIdle()
        assertEquals(10, app.host.audioSettings.value.moneyChangeSoundThreshold)

        // Filter to Money received (which is expanded by default)
        composeRule.onNodeWithTag("sound_ui_sounds_search").performTextInput("Money received")
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_ui_sounds_list")
        val _ = list.performScrollToNode(hasTestTag("sound_ui_event_card_money_increase"))
        composeRule.waitForIdle()

        // Malformed UUID must NOT be persisted
        val uuidField = composeRule.onNodeWithTag("sound_ui_event_uuid_money_increase")
        uuidField.performTextInput("not-a-valid-uuid")
        composeRule.waitForIdle()
        assertNull(app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))

        // Null sentinel UUID must NOT be persisted
        uuidField.performTextClearance()
        uuidField.performTextInput("00000000-0000-0000-0000-000000000000")
        composeRule.waitForIdle()
        assertNull(app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))

        // Valid UUID IS persisted
        val validUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        uuidField.performTextClearance()
        uuidField.performTextInput(validUuid.toString())
        composeRule.waitForIdle()
        assertEquals(validUuid, app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))

        // Toggle per-event mute switch
        val _ = composeRule.onNodeWithTag("sound_ui_event_switch_money_increase").performClick()
        composeRule.waitForIdle()
        assertTrue(UiSoundEffect.MONEY_INCREASE in app.host.audioSettings.value.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.MONEY_DECREASE in app.host.audioSettings.value.mutedUiSoundEffects)

        // Reset clears custom UUID and unmutes
        val _ = composeRule.onNodeWithTag("sound_ui_event_reset_money_increase").performClick()
        composeRule.waitForIdle()
        assertNull(app.host.audioSettings.value.customSoundUuidFor(UiSoundEffect.MONEY_INCREASE))
        assertFalse(UiSoundEffect.MONEY_INCREASE in app.host.audioSettings.value.mutedUiSoundEffects)
    }

    @Test
    fun uiSoundInventoryPickerDialogUsesLinkpointStateBlockForEmptyState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                UiSoundInventoryPickerDialog(
                    host = app.host,
                    effect = UiSoundEffect.MONEY_INCREASE,
                    onSelectSound = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_ui_picker_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("linkpoint_state_block_empty").assertIsDisplayed()
    }
}
