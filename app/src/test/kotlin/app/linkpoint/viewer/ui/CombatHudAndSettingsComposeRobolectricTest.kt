package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsToggleable
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.isHeading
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
import app.linkpoint.core.model.MeanCollisionType
import app.linkpoint.core.model.RegionCombatSettings
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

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

    @Test
    fun combatStatusSheetExposesHealthProgressSemanticsAndLowHealthIndicator() {
        var health by mutableFloatStateOf(25f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                CombatStatusSheetContent(
                    health = health,
                    regionCombatSettings = RegionCombatSettings(supportsCombat2 = true, loaded = true),
                    combatLog = emptyList(),
                    damageAlertSoundOn = true,
                    healthReductionThreshold = 10,
                    onToggleDamageAlertSound = {},
                    onSelectThreshold = {},
                    onOpenRegionCombatSettings = {},
                )
            }
        }

        val healthBar = composeRule.onNodeWithTag("combat_status_health_bar")
        val _ = healthBar.assert(hasProgressBarRangeInfo(ProgressBarRangeInfo(25f, 0f..100f)))
        val lowCd = healthBar.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
        assertNotNull(lowCd)
        assertTrue("Expected health bar CD to include percentage: $lowCd", lowCd!!.contains("25%"))
        assertTrue("Expected low-health bar CD to mention low health: $lowCd", lowCd.contains("low", ignoreCase = true))

        val lowIndicator = composeRule.onNodeWithTag("combat_status_low_health_indicator")
        val _ = lowIndicator.assertIsDisplayed()
        val _ = lowIndicator.assertTextContains("Low Health", substring = true)

        // Above low-health threshold (>= 35%): indicator hides and progress updates
        health = 78f
        composeRule.waitForIdle()

        val _ = healthBar.assert(hasProgressBarRangeInfo(ProgressBarRangeInfo(78f, 0f..100f)))
        composeRule.onNodeWithTag("combat_status_low_health_indicator").assertDoesNotExist()
    }

    @Test
    fun combatStatusSheetExposesHeadingMergedLogRowsPoliteLiveRegionAndAlertControls() {
        var damageAlertSoundOn by mutableStateOf(true)
        var threshold by mutableIntStateOf(10)

        val entries = listOf(
            CombatLogEntry(
                id = 1L,
                timestampMs = 1_700_000_000_000L,
                kind = CombatLogEventKind.RESET,
                deltaHealth = 0f,
                resultingHealth = 100f,
                detail = "Region Reset",
            ),
            CombatLogEntry(
                id = 2L,
                timestampMs = 1_700_000_060_000L,
                kind = CombatLogEventKind.COLLISION,
                deltaHealth = 0f,
                resultingHealth = 100f,
                sourceName = "Shield",
                detail = "Collision",
            ),
            CombatLogEntry(
                id = 3L,
                timestampMs = 1_700_000_120_000L,
                kind = CombatLogEventKind.HEAL,
                deltaHealth = 12f,
                resultingHealth = 88f,
                sourceName = "Medkit",
                detail = "Regen",
            ),
            CombatLogEntry(
                id = 4L,
                timestampMs = 1_700_000_180_000L,
                kind = CombatLogEventKind.DAMAGE,
                deltaHealth = 0f,
                resultingHealth = 64f,
                sourceName = "Spike Trap",
                detail = "Zero-Delta Damage",
            ),
            CombatLogEntry(
                id = 5L,
                timestampMs = 1_700_000_240_000L,
                kind = CombatLogEventKind.DEATH,
                deltaHealth = 0f,
                resultingHealth = 0f,
                sourceName = "Lava",
                detail = "Eliminated",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                CombatStatusSheetContent(
                    health = 64f,
                    regionCombatSettings = RegionCombatSettings(supportsCombat2 = true, loaded = true),
                    combatLog = entries,
                    damageAlertSoundOn = damageAlertSoundOn,
                    healthReductionThreshold = threshold,
                    onToggleDamageAlertSound = { damageAlertSoundOn = it },
                    onSelectThreshold = { threshold = it },
                    onOpenRegionCombatSettings = {},
                )
            }
        }

        // Heading semantics on Combat Log section title
        val _ = composeRule.onNodeWithTag("combat_log_heading").assert(isHeading())

        // Polite live region on newest entry only, NOT on the full combat_log_list container
        val listLiveRegion = composeRule.onNodeWithTag("combat_log_list")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion)
        assertNull("combat_log_list container must not set liveRegion", listLiveRegion)

        val newestRow = composeRule.onNodeWithTag("combat_log_row_5")
        val newestNode = newestRow.fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, newestNode.config.getOrNull(SemanticsProperties.LiveRegion))
        assertTrue("CombatLogRow should merge descendants into one focus stop", newestNode.children.isEmpty())
        val _ = newestRow.assertTextContains("Death 0 HP", substring = true)
        val _ = newestRow.assertTextContains("Lava (Eliminated)", substring = true)

        val damageZeroDeltaRow = composeRule.onNodeWithTag("combat_log_row_4")
        val damageNode = damageZeroDeltaRow.fetchSemanticsNode()
        assertNull("Older rows must not set liveRegion", damageNode.config.getOrNull(SemanticsProperties.LiveRegion))
        assertTrue("CombatLogRow should merge descendants into one focus stop", damageNode.children.isEmpty())
        val _ = damageZeroDeltaRow.assertTextContains("Damage 64 HP", substring = true)

        val _ = composeRule.onNodeWithTag("combat_log_row_3").assertTextContains("Heal +12 HP", substring = true)
        val _ = composeRule.onNodeWithTag("combat_log_row_2").assertTextContains("Hit", substring = true)
        val _ = composeRule.onNodeWithTag("combat_log_row_1").assertTextContains("Reset", substring = true)

        // Merged ThemedSwitchRow with Role.Switch
        val switchRow = composeRule.onNodeWithTag("combat_damage_alert_sound_switch")
        val _ = switchRow.performScrollTo()
        val _ = switchRow.assertIsToggleable()
        val _ = switchRow.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        val _ = switchRow.performClick()
        composeRule.waitForIdle()
        assertFalse("Clicking ThemedSwitchRow should toggle damageAlertSoundOn", damageAlertSoundOn)

        // Re-enable switch so threshold dropdown is enabled
        val _ = switchRow.performClick()
        composeRule.waitForIdle()
        assertTrue(damageAlertSoundOn)

        // Threshold dropdown trigger exposes contentDescription, expandable state, and selected option
        val thresholdBtn = composeRule.onNodeWithTag("combat_damage_threshold_button")
        val _ = thresholdBtn.performScrollTo()
        val thresholdCd = thresholdBtn.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
        assertNotNull(thresholdCd)
        assertTrue("Threshold button CD should describe threshold: $thresholdCd", thresholdCd!!.contains("10%"))
        assertEquals(
            "Collapsed",
            thresholdBtn.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val _ = thresholdBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Expanded",
            thresholdBtn.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val _ = composeRule.onNodeWithTag("combat_threshold_option_10").assertIsSelected()
        val _ = composeRule.onNodeWithTag("combat_threshold_option_25").assertIsNotSelected()
    }

    @Test
    fun combatSettingsDialogExposesAccessibleHeadingSelectableGroupFieldErrorsAndAssertiveBanner() {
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
                    onApply = {},
                )
            }
        }

        // Heading on On Death label and SelectableGroup on chip FlowRow
        val onDeathHeading = composeRule.onNodeWithTag("combat_settings_on_death_heading")
        val _ = onDeathHeading.performScrollTo()
        val _ = onDeathHeading.assert(isHeading())

        val onDeathGroup = composeRule.onNodeWithTag("combat_settings_on_death_group")
        val _ = onDeathGroup.performScrollTo()
        val _ = onDeathGroup.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        // Enter out-of-range values into all four numeric inputs
        val dpsInput = composeRule.onNodeWithTag("combat_settings_dps_throttle_input")
        val _ = dpsInput.performScrollTo()
        dpsInput.performTextClearance()
        dpsInput.performTextInput("-1")

        val limitInput = composeRule.onNodeWithTag("combat_settings_damage_limit_input")
        val _ = limitInput.performScrollTo()
        limitInput.performTextClearance()
        limitInput.performTextInput("99999")

        val hpsInput = composeRule.onNodeWithTag("combat_settings_hps_regen_input")
        val _ = hpsInput.performScrollTo()
        hpsInput.performTextClearance()
        hpsInput.performTextInput("999")

        val invulnInput = composeRule.onNodeWithTag("combat_settings_invuln_time_input")
        val _ = invulnInput.performScrollTo()
        invulnInput.performTextClearance()
        invulnInput.performTextInput("999")

        val applyBtn = composeRule.onNodeWithTag("combat_settings_apply_btn")
        val _ = applyBtn.performScrollTo()
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        // Assertive live-region banner
        val banner = composeRule.onNodeWithTag("combat_settings_validation_error")
        val _ = banner.performScrollTo()
        val _ = banner.assertIsDisplayed()
        assertEquals(
            LiveRegionMode.Assertive,
            banner.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
        )

        // Per-field SemanticsProperties.Error with range-specific messages
        val dpsError = dpsInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)
        assertNotNull(dpsError)
        assertTrue("Expected DPS range in error: $dpsError", dpsError!!.contains("0 and 10000"))

        val limitError = limitInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)
        assertNotNull(limitError)
        assertTrue("Expected damage limit range in error: $limitError", limitError!!.contains("0 and 10000"))

        val hpsError = hpsInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)
        assertNotNull(hpsError)
        assertTrue("Expected HPS range in error: $hpsError", hpsError!!.contains("0 and 100"))

        val invulnError = invulnInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)
        assertNotNull(invulnError)
        assertTrue("Expected invulnerability range in error: $invulnError", invulnError!!.contains("0 and 300"))
    }

    @Test
    fun combatLogRowLocalizesStructuredEntriesAndRecomputesTimestampOnLocaleSwitch() {
        val sampleTimestampMs = 1_700_000_000_000L
        var activeLocale by mutableStateOf(Locale.US)
        val entries = listOf(
            CombatLogEntry(
                id = 10L,
                timestampMs = sampleTimestampMs,
                kind = CombatLogEventKind.DAMAGE,
                deltaHealth = -18f,
                resultingHealth = 82f,
            ),
            CombatLogEntry(
                id = 11L,
                timestampMs = sampleTimestampMs,
                kind = CombatLogEventKind.COLLISION,
                deltaHealth = 0f,
                resultingHealth = 82f,
                sourceName = "Turret Alpha",
                collisionType = MeanCollisionType.PHYSICAL_OBJECT,
            ),
            CombatLogEntry(
                id = 12L,
                timestampMs = sampleTimestampMs,
                kind = CombatLogEventKind.HEAL,
                deltaHealth = 6f,
                resultingHealth = 88f,
            ),
            CombatLogEntry(
                id = 13L,
                timestampMs = sampleTimestampMs,
                kind = CombatLogEventKind.DEATH,
                deltaHealth = -88f,
                resultingHealth = 0f,
            ),
        )

        composeRule.setContent {
            val baseConfig = LocalConfiguration.current
            val localizedConfig = Configuration(baseConfig).apply { setLocale(activeLocale) }
            CompositionLocalProvider(LocalConfiguration provides localizedConfig) {
                LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                    CombatStatusSheetContent(
                        health = 82f,
                        regionCombatSettings = RegionCombatSettings(
                            allowDamage = true,
                            hpsRegenRate = 1.5f,
                            dpsThrottle = 12.5f,
                            onDeathAction = CombatDeathAction.TELEPORT_HOME,
                            supportsCombat2 = true,
                            loaded = true,
                        ),
                        combatLog = entries,
                        damageAlertSoundOn = true,
                        healthReductionThreshold = 10,
                        onToggleDamageAlertSound = {},
                        onSelectThreshold = {},
                        onOpenRegionCombatSettings = {},
                    )
                }
            }
        }

        val usTime = LocaleFormatters.formatLocalizedShortTime(sampleTimestampMs, locale = Locale.US)
        val _ = composeRule.onNodeWithTag("combat_log_row_10").assertTextContains(usTime, substring = true)
        val _ = composeRule.onNodeWithTag("combat_log_row_10").assertTextContains("Damage -18 HP", substring = true)
        val _ = composeRule.onNodeWithTag("combat_log_row_11")
            .assertTextContains("Turret Alpha (hit you with a physical object)", substring = true)
        val _ = composeRule.onNodeWithTag("combat_log_row_12").assertTextContains("Health Regen", substring = true)
        val _ = composeRule.onNodeWithTag("combat_log_row_13").assertTextContains("Incapacitated", substring = true)
        assertEquals("1.5", formatCombatRate(1.5f, Locale.US))
        assertEquals("1,5", formatCombatRate(1.5f, Locale.GERMANY))
        assertEquals("2", formatCombatRate(2.0f, Locale.GERMANY))

        // Switch locale to Germany -> timestamp recomputes to 24-hour German short time
        activeLocale = Locale.GERMANY
        composeRule.waitForIdle()

        val deTime = LocaleFormatters.formatLocalizedShortTime(sampleTimestampMs, locale = Locale.GERMANY)
        val _ = composeRule.onNodeWithTag("combat_log_row_10").assertTextContains(deTime, substring = true)
    }

    @Test
    fun combatSettingsDialogFormatsAndAcceptsCommaDecimalInputsInGermanLocale() {
        var appliedSettings: RegionCombatSettings? = null
        assertEquals("1,5", formatNumericField(1.5f, Locale.GERMANY))
        assertEquals("1.5", formatNumericField(1.5f, Locale.US))
        assertEquals("50", formatNumericField(50f, Locale.GERMANY))

        composeRule.setContent {
            val baseConfig = LocalConfiguration.current
            val deConfig = Configuration(baseConfig).apply { setLocale(Locale.GERMANY) }
            CompositionLocalProvider(LocalConfiguration provides deConfig) {
                LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                    CombatSettingsDialogContent(
                        initialSettings = RegionCombatSettings(
                            allowDamage = true,
                            dpsThrottle = 12.5f,
                            damageLimit = 99.5f,
                            hpsRegenRate = 2.5f,
                            invulnerabilityTimeSeconds = 1.5f,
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
        }

        val dpsInput = composeRule.onNodeWithTag("combat_settings_dps_throttle_input")
        val _ = dpsInput.performScrollTo()
        val _ = dpsInput.assertTextContains("12,5", substring = true)
        dpsInput.performTextClearance()
        dpsInput.performTextInput("1,5")

        val limitInput = composeRule.onNodeWithTag("combat_settings_damage_limit_input")
        val _ = limitInput.performScrollTo()
        limitInput.performTextClearance()
        limitInput.performTextInput("75,5")

        val hpsInput = composeRule.onNodeWithTag("combat_settings_hps_regen_input")
        val _ = hpsInput.performScrollTo()
        hpsInput.performTextClearance()
        hpsInput.performTextInput("3,5")

        val invulnInput = composeRule.onNodeWithTag("combat_settings_invuln_time_input")
        val _ = invulnInput.performScrollTo()
        invulnInput.performTextClearance()
        invulnInput.performTextInput("4.5")

        val applyBtn = composeRule.onNodeWithTag("combat_settings_apply_btn")
        val _ = applyBtn.performScrollTo()
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        val saved = requireNotNull(appliedSettings) {
            "Comma-decimal and dot-decimal inputs must save in German locale"
        }
        assertEquals(1.5f, saved.dpsThrottle, 0.001f)
        assertEquals(75.5f, saved.damageLimit, 0.001f)
        assertEquals(3.5f, saved.hpsRegenRate, 0.001f)
        assertEquals(4.5f, saved.invulnerabilityTimeSeconds, 0.001f)
    }
}
