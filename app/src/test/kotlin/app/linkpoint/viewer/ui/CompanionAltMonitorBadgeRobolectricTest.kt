package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port")
class CompanionAltMonitorBadgeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun LocalizedBadgeContent(languageTag: String, content: @Composable () -> Unit) {
        val baseContext = LocalContext.current
        val baseConfig = LocalConfiguration.current
        val locale = remember(languageTag) { Locale.forLanguageTag(languageTag) }
        val localizedConfig = remember(baseConfig, locale) {
            Configuration(baseConfig).apply { setLocales(LocaleList(locale)) }
        }
        val localizedContext = remember(baseContext, localizedConfig) {
            baseContext.createConfigurationContext(localizedConfig)
        }
        CompositionLocalProvider(
            LocalConfiguration provides localizedConfig,
            LocalContext provides localizedContext,
        ) {
            LinkpointTheme(palette = Palettes.ALL.first(), content = content)
        }
    }

    @Test
    fun unreadStateIsAnnouncedWithoutExpandingTheCompactBadge() {
        val unreadCount = mutableIntStateOf(0)
        var opens = 0
        composeRule.setContent {
            LocalizedBadgeContent("en-US") {
                CompanionAltMonitorBadge(
                    activeCount = 2,
                    unreadCount = unreadCount.intValue,
                    onOpen = { opens++ },
                )
            }
        }

        val badge = composeRule.onNodeWithTag("topbar_alt_monitor_badge")
        badge.assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Alts · 2")
        assertEquals("Open Alt Monitor", badge.fetchSemanticsNode().config[SemanticsActions.OnClick].label)

        for (count in listOf(0, 1, 3, 0)) {
            composeRule.runOnIdle { unreadCount.intValue = count }
            badge.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "$count unread"))
            composeRule.onNodeWithText("Alts · 2", useUnmergedTree = true).assertIsDisplayed()
        }
        badge.performClick()
        composeRule.runOnIdle { assertEquals(1, opens) }
    }

    @Test
    fun unreadStateUsesLocaleQuantityForms() {
        val unreadCount = mutableIntStateOf(1)
        composeRule.setContent {
            LocalizedBadgeContent("ru-RU") {
                CompanionAltMonitorBadge(
                    activeCount = 2,
                    unreadCount = unreadCount.intValue,
                    onOpen = {},
                )
            }
        }

        val badge = composeRule.onNodeWithTag("topbar_alt_monitor_badge")
        val expected = mapOf(
            1 to "1 непрочитанное",
            2 to "2 непрочитанных",
            5 to "5 непрочитанных",
        )
        for ((count, label) in expected) {
            composeRule.runOnIdle { unreadCount.intValue = count }
            badge.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, label))
        }
    }
}
