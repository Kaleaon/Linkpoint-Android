package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RadarAgeAndSeenComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun radarRowDisplaysAgeSeenTelemetryYoungBadgeAndSortOptions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nowMs = System.currentTimeMillis()
        val rookieId = UUID(0L, 9501L)
        val veteranId = UUID(0L, 9502L)
        val unknownId = UUID(0L, 9503L)

        app.host.setRadarAlertAgeEnabled(true)
        app.host.setRadarAlertAgeDays(7)
        setSessionFlow(
            app.host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = rookieId,
                    name = "Mina Sol",
                    x = 132,
                    y = 128,
                    z = 25,
                    distance = 6.0,
                    firstSeenMs = nowMs - 2 * 60_000L,
                    accountAgeDays = 3,
                ),
                NearbyAvatar(
                    id = veteranId,
                    name = "Elena Vance",
                    x = 140,
                    y = 128,
                    z = 25,
                    distance = 14.0,
                    firstSeenMs = nowMs - 45 * 60_000L,
                    accountAgeDays = 1533,
                ),
                NearbyAvatar(
                    id = unknownId,
                    name = "Mystery Guest",
                    x = 145,
                    y = 128,
                    z = 25,
                    distance = 19.0,
                    firstSeenMs = null,
                    accountAgeDays = null,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
            ) {
                Box(modifier = Modifier.width(411.dp).height(891.dp)) {
                    RadarScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // Young avatar badge renders for Mina Sol (3d <= 7d) and not for Elena Vance
        val rookieBadgeTag = "radar_young_avatar_badge_$rookieId"
        composeRule.onNodeWithTag(rookieBadgeTag, useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionEquals("3d old")
        val veteranBadgeTag = "radar_young_avatar_badge_$veteranId"
        composeRule.onNodeWithTag(veteranBadgeTag, useUnmergedTree = true).assertDoesNotExist()

        // Compact age & seen telemetry renders for known and unknown avatars
        composeRule.onNodeWithTag("radar_age_seen_telemetry_$rookieId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Age 3d", substring = true)
        composeRule.onNodeWithTag("radar_age_seen_telemetry_$unknownId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Age — · Seen —", substring = true)

        // Open sort dropdown and verify Account Age & Time in Region options
        composeRule.onNodeWithTag("radar_filter_chip_strip").performScrollToNode(hasTestTag("radar_sort_chip"))
        composeRule.onNodeWithTag("radar_sort_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("radar_sort_option_age").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_sort_option_time_in_region").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_sort_option_age").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("radar_sort_chip").assertTextContains("Account Age", substring = true)
    }

    @Test
    fun radarPresenceAlertsBottomSheetControlsAgeAlertsAndCustomThreshold() {
        var ageEnabled by mutableStateOf(false)
        var ageDays by mutableIntStateOf(7)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
            ) {
                RadarPresenceAlertsBottomSheet(
                    chatRangeEnabled = true,
                    onChatRangeChange = {},
                    drawDistanceEnabled = false,
                    onDrawDistanceChange = {},
                    regionEnabled = false,
                    onRegionChange = {},
                    localChatEnabled = true,
                    onLocalChatChange = {},
                    toastEnabled = true,
                    onToastChange = {},
                    soundEnabled = false,
                    onSoundChange = {},
                    backgroundEnabled = false,
                    onBackgroundChange = {},
                    onDismiss = {},
                    ageAlertEnabled = ageEnabled,
                    onAgeAlertEnabledChange = { ageEnabled = it },
                    ageAlertDays = ageDays,
                    onAgeAlertDaysChange = { ageDays = it },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("radar_alerts_age_section").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_alert_age_switch").performClick()
        composeRule.waitForIdle()
        assertTrue(ageEnabled)

        composeRule.onNodeWithTag("radar_alert_age_threshold_30").performClick()
        composeRule.waitForIdle()
        assertEquals(30, ageDays)

        // Open Custom input, enter 45, and apply
        composeRule.onNodeWithTag("radar_alert_age_threshold_custom").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("radar_alert_age_threshold_custom_input").performTextClearance()
        composeRule.onNodeWithTag("radar_alert_age_threshold_custom_input").performTextInput("45")
        composeRule.onNodeWithTag("radar_alert_age_threshold_custom_apply").performClick()
        composeRule.waitForIdle()
        assertEquals(45, ageDays)
    }
}
