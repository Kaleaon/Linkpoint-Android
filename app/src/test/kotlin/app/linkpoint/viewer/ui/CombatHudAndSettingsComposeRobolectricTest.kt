package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.CombatDeathAction
import app.linkpoint.core.model.CombatLogEntry
import app.linkpoint.core.model.CombatLogEventKind
import app.linkpoint.core.model.RegionCombatSettings
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CombatHudAndSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun healthHudChipAppearsOnlyWhenDamageEnabledAndOpensCombatStatusSheet() {
        var damageEnabled by mutableStateOf(false)
        var health by mutableFloatStateOf(64f)
        var sheetOpen by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                if (damageEnabled) {
                    CombatHealthHudChip(
                        health = health,
                        active = sheetOpen,
                        onClick = { sheetOpen = !sheetOpen },
                    )
                }
                if (sheetOpen) {
                    CombatStatusSheetContent(
                        health = health,
                        regionCombatSettings = RegionCombatSettings(
                            allowDamage = true,
                            hpsRegenRate = 2f,
                            dpsThrottle = 50f,
                            onDeathAction = CombatDeathAction.TELEPORT_HOME,
                            supportsCombat2 = true,
                            loaded = true,
                        ),
                        combatLog = listOf(
                            CombatLogEntry(
                                id = 1L,
                                timestampMs = 1_700_000_000_000L,
                                kind = CombatLogEventKind.DAMAGE,
                                deltaHealth = -18f,
                                resultingHealth = 64f,
                                sourceName = "Laser Turret",
                                detail = "Object Hit",
                            ),
                        ),
                        damageAlertSoundOn = true,
                        healthReductionThreshold = 10,
                        onToggleDamageAlertSound = {},
                        onSelectThreshold = {},
                        onOpenRegionCombatSettings = {},
                    )
                }
            }
        }

        // Hidden when damage is disabled
        composeRule.onNodeWithTag("world_combat_health_chip").assertDoesNotExist()

        // Appears when damage is enabled, has >=48dp touch target, and opens Combat Status sheet
        damageEnabled = true
        composeRule.waitForIdle()

        val chip = composeRule.onNodeWithTag("world_combat_health_chip")
        val _ = chip.assertIsDisplayed()
        val _ = chip.assertWidthIsAtLeast(48.dp)
        val _ = chip.assertHeightIsAtLeast(48.dp)
        val _ = chip.assertTextContains("64%", substring = true)

        val _ = chip.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("combat_status_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("combat_status_health_value").assertTextContains("64 / 100")
        val _ = composeRule.onNodeWithTag("combat_log_list").assertIsDisplayed()
    }

    @Test
    fun combatSettingsDialogValidatesInputsBeforeSubmission() {
        var appliedSettings: RegionCombatSettings? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                CombatSettingsDialogContent(
                    initialSettings = RegionCombatSettings(
                        allowDamage = true,
                        dpsThrottle = 50f,
                        damageLimit = 100f,
                        hpsRegenRate = 2f,
                        invulnerabilityTimeSeconds = 5f,
                        supportsCombat2 = true,
                        loaded = true,
                    ),
                    canEdit = true,
                    canManageEstate = true,
                    onDismiss = {},
                    onApply = { appliedSettings = it },
                )
            }
        }

        // Enter out-of-range HPS regen (> 100) and try applying -> blocked with validation error
        val hpsInput = composeRule.onNodeWithTag("combat_settings_hps_regen_input")
        val _ = hpsInput.performScrollTo()
        hpsInput.performTextClearance()
        hpsInput.performTextInput("999")

        val applyBtn = composeRule.onNodeWithTag("combat_settings_apply_btn")
        val _ = applyBtn.performScrollTo()
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        assertNull("Out-of-range settings must not be submitted", appliedSettings)
        val _ = composeRule.onNodeWithTag("combat_settings_validation_error").assertIsDisplayed()

        // Fix to valid value (5) and submit -> succeeds
        val _ = hpsInput.performScrollTo()
        hpsInput.performTextClearance()
        hpsInput.performTextInput("5")
        val _ = applyBtn.performScrollTo()
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        assertTrue(appliedSettings != null)
        assertEquals(5f, appliedSettings!!.hpsRegenRate, 0.001f)
    }
}
