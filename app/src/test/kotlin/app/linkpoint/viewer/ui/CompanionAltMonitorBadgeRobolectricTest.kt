package app.linkpoint.viewer.ui

import androidx.compose.runtime.mutableIntStateOf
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
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h915dp-port")
class CompanionAltMonitorBadgeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun unreadStateIsAnnouncedWithoutExpandingTheCompactBadge() {
        val unreadCount = mutableIntStateOf(0)
        var opens = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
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
    @Config(qualifiers = "ru-rRU-w412dp-h915dp-port")
    fun unreadStateUsesLocaleQuantityForms() {
        val unreadCount = mutableIntStateOf(1)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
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
