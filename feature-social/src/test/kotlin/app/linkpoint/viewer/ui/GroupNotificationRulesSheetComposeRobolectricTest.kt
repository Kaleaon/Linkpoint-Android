package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.GroupSilenceDuration
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GroupNotificationRulesSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun editDeliveryModeQuietHoursKeywordsAndSaveEmitsUpdatedRule() {
        var savedRule: GroupNotificationRule? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GroupNotificationRulesSheet(
                    groupName = "SL Builders Guild",
                    initialRule = GroupNotificationRule(),
                    activeSilenceRule = null,
                    onSaveRule = { savedRule = it },
                    onQuickSnooze = {},
                    onUnmute = {},
                    onDismiss = {},
                )
            }
        }

        // Verify touch targets >= 48dp on key controls.
        val saveButton = composeRule.onNodeWithTag("group_notif_rules_save_button")
        val _ = saveButton.assertIsDisplayed()
        val _ = saveButton.assertHeightIsAtLeast(48.dp)

        val snoozeButton = composeRule.onNodeWithTag("group_notif_rules_snooze_button")
        val _ = snoozeButton.assertIsDisplayed()
        val _ = snoozeButton.assertWidthIsAtLeast(48.dp)
        val _ = snoozeButton.assertHeightIsAtLeast(48.dp)

        // Delivery Mode is expanded by default; Quiet Hours and keyword accordions start collapsed.
        composeRule.onNodeWithTag("group_notif_quiet_hours_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("group_notif_spam_keyword_input").assertDoesNotExist()
        composeRule.onNodeWithTag("group_notif_watched_keyword_input").assertDoesNotExist()

        // Select Batched digest mode and pick 60 min interval.
        val _ = composeRule.onNodeWithTag("group_notif_mode_digest").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notif_digest_interval_60").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Expand Quiet hours accordion, enable Quiet hours, toggle Saturday (day 6), and disable mention breakthrough.
        val _ = composeRule.onNodeWithTag("group_notif_quiet_hours_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notif_quiet_hours_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notif_quiet_day_6").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notif_allow_mentions_quiet_switch").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Expand Muted spam keywords and Watched keywords accordions, then add keywords.
        val _ = composeRule.onNodeWithTag("group_notif_spam_keywords_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("group_notif_spam_keyword_input").performScrollTo().performTextInput("giveaway")
        val _ = composeRule.onNodeWithTag("group_notif_spam_keyword_add").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notif_spam_chip_giveaway").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("group_notif_watched_keywords_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("group_notif_watched_keyword_input").performScrollTo().performTextInput("deploy")
        val _ = composeRule.onNodeWithTag("group_notif_watched_keyword_add").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notif_watched_chip_deploy").performScrollTo().assertIsDisplayed()

        // Save rules.
        val _ = saveButton.performClick()
        composeRule.waitForIdle()

        val result = savedRule
        assertNotNull(result)
        assertEquals(GroupNotificationDeliveryMode.BATCHED_DIGEST, result?.deliveryMode)
        assertEquals(60, result?.digestIntervalMinutes)
        assertNotNull(result?.quietHours)
        assertTrue(6 in (result?.quietHours?.daysOfWeek ?: emptySet()))
        assertFalse(result?.allowMentionsDuringQuietHours ?: true)
        assertEquals("giveaway", result?.negativeKeywords)
        assertEquals("deploy", result?.positiveKeywords)
    }

    @Test
    fun snoozeDropdownTriggersTemporarySnoozeWithoutLosingRules() {
        var snoozeDuration: GroupSilenceDuration? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GroupNotificationRulesSheet(
                    groupName = "SL Builders Guild",
                    initialRule = GroupNotificationRule(deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST),
                    activeSilenceRule = null,
                    onSaveRule = {},
                    onQuickSnooze = { snoozeDuration = it },
                    onUnmute = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("group_notif_rules_snooze_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notif_rules_snooze_15m").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(GroupSilenceDuration.FIFTEEN_MINUTES, snoozeDuration)
    }

    @Test
    fun quietHoursRangeButtonAndDayChipsRespectDisabledStateWhenQuietHoursOff() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                GroupNotificationRulesSheetContent(
                    groupName = "SL Builders Guild",
                    initialRule = GroupNotificationRule(quietHours = null),
                    activeSilenceRule = null,
                    onSaveRule = {},
                    onQuickSnooze = {},
                    onUnmute = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Expand Quiet Hours accordion before verifying controls.
        val _ = composeRule.onNodeWithTag("group_notif_quiet_hours_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        // When quiet hours are disabled, the range button and all day chips report disabled semantics.
        val _ = composeRule.onNodeWithTag("group_notif_quiet_hours_range_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
        for (day in 1..7) {
            val _ = composeRule.onNodeWithTag("group_notif_quiet_day_$day")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsNotEnabled()
        }

        // Enabling quiet hours enables both the range button and the day chips.
        val _ = composeRule.onNodeWithTag("group_notif_quiet_hours_switch").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_notif_quiet_hours_range_button")
            .performScrollTo()
            .assertIsEnabled()
        for (day in 1..7) {
            val _ = composeRule.onNodeWithTag("group_notif_quiet_day_$day")
                .performScrollTo()
                .assertIsEnabled()
        }
    }
}
