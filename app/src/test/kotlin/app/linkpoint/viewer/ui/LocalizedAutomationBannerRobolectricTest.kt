package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.AutomationPowerCause
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.core.mcp.AutomationTriggerPayload
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.AutomationBannerAction
import app.linkpoint.viewer.AutomationBannerEvent
import app.linkpoint.viewer.AutomationBannerState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class LocalizedAutomationBannerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun contextForLocale(locale: Locale): Context {
        val base = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    private fun allTriggerPayloads(): List<AutomationTriggerPayload> {
        val window = AutomationScheduleWindow(
            startMinuteOfDay = 20 * 60,
            endMinuteOfDay = 2 * 60,
            daysOfWeek = setOf(5, 6),
        )
        return listOf(
            AutomationTriggerPayload.RegionEntered("Custom Rule", "Neon District"),
            AutomationTriggerPayload.RegionEntered("Custom Rule", null),
            AutomationTriggerPayload.ParcelEntered("Custom Rule", "Mainstage"),
            AutomationTriggerPayload.ParcelEntered("Custom Rule", null),
            AutomationTriggerPayload.RegionMaturityEntered("Custom Rule", RegionRatingKind.ADULT),
            AutomationTriggerPayload.CrowdCountHigh("Custom Rule", 1),
            AutomationTriggerPayload.CrowdCountHigh("Custom Rule", 12),
            AutomationTriggerPayload.CrowdCountLow("Custom Rule", 1),
            AutomationTriggerPayload.CrowdCountLow("Custom Rule", 4),
            AutomationTriggerPayload.FriendNearby("Custom Rule"),
            AutomationTriggerPayload.FriendOnline("Custom Rule"),
            AutomationTriggerPayload.ScheduleWindowStarted("Custom Rule", window),
            AutomationTriggerPayload.BatteryBelow("Custom Rule", 18, 20),
            AutomationTriggerPayload.BatteryAtLeast("Custom Rule", 80, 80),
            AutomationTriggerPayload.ChargerConnected("Custom Rule"),
            AutomationTriggerPayload.ChargerDisconnected("Custom Rule"),
            AutomationTriggerPayload.BatterySaverActivated("Custom Rule"),
            AutomationTriggerPayload.ThermalThrottleActivated("Custom Rule"),
            AutomationTriggerPayload.BatteryOrThermalActivated("Custom Rule", AutomationPowerCause.BATTERY_SAVER),
            AutomationTriggerPayload.BatteryOrThermalActivated("Custom Rule", AutomationPowerCause.THERMAL_THROTTLE),
            AutomationTriggerPayload.AppBackgrounded("Custom Rule"),
            AutomationTriggerPayload.BluetoothAudioConnected("Custom Rule", "Studio Pods"),
            AutomationTriggerPayload.BluetoothAudioConnected("Custom Rule", null),
            AutomationTriggerPayload.BluetoothAudioDisconnected("Custom Rule"),
            AutomationTriggerPayload.NetworkWifiConnected("Custom Rule"),
            AutomationTriggerPayload.NetworkCellularConnected("Custom Rule"),
            AutomationTriggerPayload.CarModeConnected("Custom Rule"),
            AutomationTriggerPayload.CarModeDisconnected("Custom Rule"),
        )
    }

    @Test
    fun allEighteenTriggerPayloadsAndVenueEventsLocalizeInNonEnglishLocales() {
        val enContext = contextForLocale(Locale.ENGLISH)
        val nonEnglishLocales = listOf(
            Locale.forLanguageTag("es"),
            Locale.forLanguageTag("de"),
            Locale.forLanguageTag("ja"),
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("ru"),
        )
        val payloads = allTriggerPayloads()
        assertEquals(
            AutomationTriggerType.entries.toSet(),
            payloads.map { it.triggerType }.toSet(),
        )

        for (locale in nonEnglishLocales) {
            val localizedContext = contextForLocale(locale)
            for (payload in payloads) {
                val event = AutomationBannerEvent.AutomaticRuleExecuted(
                    trigger = payload,
                    routineId = "custom_routine_1",
                    routineName = "Custom Routine",
                )
                val enText = LocalizedAutomationBanner.formatMessage(enContext, event)
                val localizedText = LocalizedAutomationBanner.formatMessage(localizedContext, event)
                assertTrue("Expected non-blank text for $locale / $payload", localizedText.isNotBlank())
                assertTrue("User-authored rule name must be preserved verbatim", localizedText.contains("Custom Rule"))
                assertNotEquals(
                    "Expected localized text for $locale / $payload to differ from English",
                    enText,
                    localizedText,
                )
            }

            val venueEvents = listOf(
                AutomationBannerEvent.VenueProfileApplied("Neon Pulse Club"),
                AutomationBannerEvent.VenueProfileApplied(null),
                AutomationBannerEvent.VenueProfileReverted("Neon Pulse Club"),
                AutomationBannerEvent.VenueProfileReverted(null),
            )
            for (venueEvent in venueEvents) {
                val enText = LocalizedAutomationBanner.formatMessage(enContext, venueEvent)
                val localizedText = LocalizedAutomationBanner.formatMessage(localizedContext, venueEvent)
                assertTrue(localizedText.isNotBlank())
                assertNotEquals("Expected localized venue banner for $locale", enText, localizedText)
            }
        }
    }

    @Test
    fun crowdCountBannersUseSingularAndPluralForms() {
        val enContext = contextForLocale(Locale.ENGLISH)
        val oneHigh = LocalizedAutomationBanner.formatMessage(
            enContext,
            AutomationBannerEvent.AutomaticRuleExecuted(
                trigger = AutomationTriggerPayload.CrowdCountHigh("Club Rule", 1),
                routineId = "custom_1",
                routineName = "Custom",
            ),
        )
        val manyHigh = LocalizedAutomationBanner.formatMessage(
            enContext,
            AutomationBannerEvent.AutomaticRuleExecuted(
                trigger = AutomationTriggerPayload.CrowdCountHigh("Club Rule", 15),
                routineId = "custom_1",
                routineName = "Custom",
            ),
        )
        assertTrue("Expected singular '1 avatar', got: $oneHigh", oneHigh.endsWith("1 avatar"))
        assertTrue("Expected plural '15 avatars', got: $manyHigh", manyHigh.endsWith("15 avatars"))

        val oneLow = LocalizedAutomationBanner.formatMessage(
            enContext,
            AutomationBannerEvent.AutomaticRuleExecuted(
                trigger = AutomationTriggerPayload.CrowdCountLow("Quiet Rule", 1),
                routineId = "custom_1",
                routineName = "Custom",
            ),
        )
        val manyLow = LocalizedAutomationBanner.formatMessage(
            enContext,
            AutomationBannerEvent.AutomaticRuleExecuted(
                trigger = AutomationTriggerPayload.CrowdCountLow("Quiet Rule", 3),
                routineId = "custom_1",
                routineName = "Custom",
            ),
        )
        assertTrue("Expected singular '1 avatar', got: $oneLow", oneLow.endsWith("1 avatar"))
        assertTrue("Expected plural '3 avatars', got: $manyLow", manyLow.endsWith("3 avatars"))

        // Russian has distinct one / few / many plural forms (1 vs 2 vs 5).
        val ruContext = contextForLocale(Locale.forLanguageTag("ru"))
        val ruOne = LocalizedAutomationBanner.formatMessage(
            ruContext,
            AutomationBannerEvent.AutomaticRuleExecuted(
                trigger = AutomationTriggerPayload.CrowdCountHigh("Club Rule", 1),
                routineId = "custom_1",
                routineName = "Custom",
            ),
        )
        val ruFew = LocalizedAutomationBanner.formatMessage(
            ruContext,
            AutomationBannerEvent.AutomaticRuleExecuted(
                trigger = AutomationTriggerPayload.CrowdCountHigh("Club Rule", 2),
                routineId = "custom_1",
                routineName = "Custom",
            ),
        )
        val ruMany = LocalizedAutomationBanner.formatMessage(
            ruContext,
            AutomationBannerEvent.AutomaticRuleExecuted(
                trigger = AutomationTriggerPayload.CrowdCountHigh("Club Rule", 5),
                routineId = "custom_1",
                routineName = "Custom",
            ),
        )
        assertNotEquals(ruOne, ruFew)
        assertNotEquals(ruFew, ruMany)
    }

    @Test
    fun builtInRoutineNameAndMaturityLocalizeWhileCustomRuleAndParcelRemainVerbatim() {
        val esContext = contextForLocale(Locale.forLanguageTag("es"))
        val builtInEvent = AutomationBannerEvent.AutomaticRuleExecuted(
            trigger = AutomationTriggerPayload.RegionMaturityEntered(
                ruleName = BuiltInRoutines.BATTERY_SAVER.name,
                maturity = RegionRatingKind.MODERATE,
            ),
            routineId = BuiltInRoutines.BATTERY_SAVER.id,
            routineName = BuiltInRoutines.BATTERY_SAVER.name,
        )
        val builtInMessage = LocalizedAutomationBanner.formatMessage(esContext, builtInEvent)
        val expectedEsBatterySaver = esContext.getString(ViewerHostR.string.quick_routine_battery_saver_name)
        val expectedEsModerate = esContext.getString(UiComponentsR.string.automation_maturity_moderate)
        assertTrue("Expected localized built-in routine name", builtInMessage.contains(expectedEsBatterySaver))
        assertTrue("Expected localized maturity label", builtInMessage.contains(expectedEsModerate))
        assertFalse("Must not leak English 'Moderate'", builtInMessage.contains("Moderate"))

        val venueMessage = LocalizedAutomationBanner.formatMessage(
            esContext,
            AutomationBannerEvent.VenueProfileApplied(parcelName = "Starlight Rooftop"),
        )
        assertTrue("Parcel name must remain verbatim", venueMessage.contains("Starlight Rooftop"))
    }

    @Test
    fun inlineBannerRecomposesImmediatelyWhenLocaleChangesAndUpdatesTalkBackAnnouncement() {
        var activeContext by mutableStateOf(contextForLocale(Locale.ENGLISH))
        val banner = AutomationBannerState(
            executionId = 42L,
            event = AutomationBannerEvent.VenueProfileReverted(parcelName = "Neon Pulse Club"),
            canUndo = true,
            isRunning = false,
            action = AutomationBannerAction.KEEP,
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalContext provides activeContext,
                LocalConfiguration provides activeContext.resources.configuration,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RoutinesAndRulesContent(
                        allRoutines = BuiltInRoutines.ALL,
                        customRoutines = emptyList(),
                        rules = DefaultAutomationRules.STARTER_RULES,
                        availableAoSetNames = emptyList(),
                        routineStatus = QuickRoutineStatus.Idle,
                        killSwitchEngaged = false,
                        bannerState = banner,
                        onBack = {},
                        onRunRoutine = {},
                        onStopRoutine = {},
                        onSaveRoutine = {},
                        onDeleteRoutine = {},
                        onMoveCustomRoutine = { _, _ -> },
                        onSaveRule = {},
                        onToggleRule = { _, _ -> },
                        onDeleteRule = {},
                        onUndoBanner = {},
                        onDismissBanner = {},
                    )
                }
            }
        }

        val expectedEn = activeContext.getString(R.string.venue_profile_banner_reverted, "Neon Pulse Club")
        val _ = composeRule.onNodeWithText(expectedEn).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(activeContext.getString(R.string.venue_profile_banner_keep)).assertIsDisplayed()

        // Switch locale live to Spanish without recreating the banner state.
        val esContext = contextForLocale(Locale.forLanguageTag("es"))
        composeRule.runOnIdle {
            activeContext = esContext
        }
        composeRule.waitForIdle()

        val expectedEs = esContext.getString(R.string.venue_profile_banner_reverted, "Neon Pulse Club")
        val expectedEsKeep = esContext.getString(R.string.venue_profile_banner_keep)
        val _ = composeRule.onNodeWithText(expectedEs).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedEsKeep).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("routines_studio_undo_banner").assert(
            SemanticsMatcher("live region announcement matches localized Spanish text") { node ->
                val desc = node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
                desc.any { it.contains(expectedEs) } ||
                    node.config.getOrElse(SemanticsProperties.Text) { emptyList() }
                        .any { it.text.contains(expectedEs) }
            },
        )
    }
}
