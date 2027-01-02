package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.ClearHistoryCategory
import app.linkpoint.viewer.ClearHistoryResult
import app.linkpoint.viewer.ClearHistoryScope
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class SaveableUiTextLocaleSwitchRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun localizedContext(base: Context, locale: Locale): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    @Test
    fun uiTextAsStringReLocalizesAcrossStateRestorationAndLocaleSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val englishContext = localizedContext(app, Locale.ENGLISH)
        val germanContext = localizedContext(app, Locale.GERMAN)
        val expectedEnglish = englishContext.getString(R.string.shell_login_save_profile_name_required)
        val expectedGerman = germanContext.getString(R.string.shell_login_save_profile_name_required)
        assertNotEquals(expectedEnglish, expectedGerman)

        var activeContext by mutableStateOf(englishContext)
        val restorationTester = StateRestorationTester(composeRule)

        restorationTester.setContent {
            CompositionLocalProvider(
                LocalContext provides activeContext,
                LocalConfiguration provides activeContext.resources.configuration,
            ) {
                val message by rememberSaveable(stateSaver = NullableUiTextSaver) {
                    mutableStateOf<UiText?>(
                        UiText.StringResource(R.string.shell_login_save_profile_name_required),
                    )
                }
                Text(
                    text = message?.asString().orEmpty(),
                    modifier = Modifier.testTag("uitext_locale_probe"),
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("uitext_locale_probe").assertTextEquals(expectedEnglish)

        activeContext = germanContext
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("uitext_locale_probe").assertTextEquals(expectedGerman)
    }

    @Test
    fun loginScreenSaveProfileFeedbackReLocalizesAfterLocaleSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = ""

        val englishContext = localizedContext(app, Locale.ENGLISH)
        val germanContext = localizedContext(app, Locale.GERMAN)
        val expectedEnglish = englishContext.getString(R.string.shell_login_save_profile_name_required)
        val expectedGerman = germanContext.getString(R.string.shell_login_save_profile_name_required)
        assertNotEquals(expectedEnglish, expectedGerman)

        var activeContext by mutableStateOf(englishContext)
        val restorationTester = StateRestorationTester(composeRule)

        restorationTester.setContent {
            val activityResultOwner = LocalActivityResultRegistryOwner.current
            CompositionLocalProvider(
                LocalContext provides activeContext,
                LocalConfiguration provides activeContext.resources.configuration,
                *(if (activityResultOwner != null) arrayOf(LocalActivityResultRegistryOwner provides activityResultOwner) else emptyArray()),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    LoginScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_secondary_options_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_save_profile_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_save_profile_feedback")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(expectedEnglish)

        activeContext = germanContext
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_save_profile_feedback")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(expectedGerman)
    }

    @Test
    fun securityBiometricSettingsPanelClearHistoryStatusReLocalizesAfterLocaleSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        val seededTeleports = listOf(
            TeleportHistoryEntry(
                regionName = "Ahern",
                regionHandle = 1L,
                x = 128f,
                y = 128f,
                z = 25f,
                timestampMs = 1_700_000_000_000L,
            ),
        )
        host.prefs.saveRecentTeleportLocations(Grid.AGNI.key, seededTeleports)
        host.recentTeleportLocations.value = seededTeleports

        val englishContext = localizedContext(app, Locale.ENGLISH)
        val germanContext = localizedContext(app, Locale.GERMAN)
        val expectedResult = ClearHistoryResult(
            scope = ClearHistoryScope.ACTIVE_GRID,
            clearedCategories = setOf(ClearHistoryCategory.TELEPORT_HISTORY),
            activeGridLabel = Grid.AGNI.label,
        )
        val expectedEnglish = formatClearHistorySummaryUiText(expectedResult).asString(englishContext)
        val expectedGerman = formatClearHistorySummaryUiText(expectedResult).asString(germanContext)
        assertNotEquals(expectedEnglish, expectedGerman)

        var activeContext by mutableStateOf(englishContext)
        val restorationTester = StateRestorationTester(composeRule)

        restorationTester.setContent {
            CompositionLocalProvider(
                LocalContext provides activeContext,
                LocalConfiguration provides activeContext.resources.configuration,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        SecurityBiometricSettingsPanel(
                            host = host,
                            accentColor = Color(0xFF57F1DB),
                            buttonShape = RoundedCornerShape(12.dp),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_clear_history_button")
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG).assertIsEnabled()
            }.isSuccess
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("settings_clear_history_status").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_clear_history_status")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(expectedEnglish)

        activeContext = germanContext
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_clear_history_status")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(expectedGerman)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun teleportScreenSlurlErrorReLocalizesAfterLocaleSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val stateField = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val englishContext = localizedContext(app, Locale.ENGLISH)
        val germanContext = localizedContext(app, Locale.GERMAN)
        val expectedEnglish = englishContext.getString(R.string.world_places_invalid_slurl)
        val expectedGerman = germanContext.getString(R.string.world_places_invalid_slurl)
        assertNotEquals(expectedEnglish, expectedGerman)

        var activeContext by mutableStateOf(englishContext)
        val restorationTester = StateRestorationTester(composeRule)

        restorationTester.setContent {
            CompositionLocalProvider(
                LocalContext provides activeContext,
                LocalConfiguration provides activeContext.resources.configuration,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    TeleportScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_slurl_input").performScrollTo()
        composeRule.onNodeWithTag("teleport_slurl_input").performTextReplacement("http://")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_resolve_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_slurl_input")
            .assertTextContains(expectedEnglish)

        activeContext = germanContext
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_slurl_input")
            .assertTextContains(expectedGerman)
    }
}
