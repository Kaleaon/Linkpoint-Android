package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.Friend
import app.linkpoint.core.tools.FriendAvailabilityHeatmap
import app.linkpoint.core.tools.FriendPresenceProfile
import app.linkpoint.core.tools.SecondLifeTime
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
class PlanMeetupSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val friendAlice = Friend(
        id = UUID.fromString("10000000-0000-0000-0000-000000000001"),
        name = "Alice Resident",
        online = true,
        rightsGiven = 0,
        rightsHas = 0,
    )
    private val friendBob = Friend(
        id = UUID.fromString("20000000-0000-0000-0000-000000000002"),
        name = "Bob Resident",
        online = false,
        rightsGiven = 0,
        rightsHas = 0,
    )

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSocialR.string.social_meetup_plan_title
            },
            pluralProvider = { name ->
                app.resources.getIdentifier(name, "plurals", app.packageName)
            },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun rendersHeatmapSchedulesEventReadyKitAndGeneratesSltInvite() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        val now = Instant.parse("2026-01-15T18:00:00Z")
        val nyZone = ZoneId.of("America/New_York")

        var aliceProfile: FriendPresenceProfile? = null
        listOf(
            "2026-01-02T01:10:00Z",
            "2026-01-09T01:05:00Z",
            "2026-01-16T01:00:00Z",
        ).forEach { iso ->
            aliceProfile = FriendAvailabilityHeatmap.recordOnlineObservation(
                existing = aliceProfile,
                friendId = friendAlice.id,
                timestampMs = Instant.parse(iso).toEpochMilli(),
            )
        }
        val bobProfile = FriendAvailabilityHeatmap.recordOnlineObservation(
            existing = null,
            friendId = friendBob.id,
            timestampMs = Instant.parse("2026-01-09T01:20:00Z").toEpochMilli(),
        )

        var scheduled: ScheduledEventReminder? = null
        var sentInviteText: String? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PlanMeetupSheet(
                        host = host,
                        target = MeetupPlannerTarget(
                            title = "Friday Builders",
                            friends = listOf(friendAlice, friendBob),
                        ),
                        mutedIds = emptySet(),
                        onDismiss = {},
                        nowInstant = now,
                        localZone = nyZone,
                        profilesOverride = mapOf(
                            friendAlice.id to requireNotNull(aliceProfile),
                            friendBob.id to bobProfile,
                        ),
                        historyEnabledOverride = true,
                        onScheduleReminderOverride = { scheduled = it },
                        onSendInviteOverride = { text, _ -> sentInviteText = text },
                    )
                }
            }

            composeRule.onNodeWithTag("plan_meetup_sheet").assertIsDisplayed()
            composeRule.onNodeWithTag("plan_meetup_heatmap_card").assertIsDisplayed()
            composeRule.onNodeWithTag("plan_meetup_filter_weekdays").performClick()
            composeRule.onNodeWithTag("plan_meetup_filter_all").performClick()
            composeRule.onNodeWithTag("plan_meetup_window_card_0").performScrollTo().performClick()

            // Send SLT invite
            composeRule.onNodeWithTag("plan_meetup_send_invite_btn").performClick()
            assertNotNull(sentInviteText)
            val parsedSlt = SecondLifeTime.extractTimeExpressions(
                text = requireNotNull(sentInviteText),
                clock = Clock.fixed(now, ZoneOffset.UTC),
                localZone = nyZone,
            )
            assertTrue("Expected invite text to contain parseable SLT timestamp: $sentInviteText", parsedSlt.isNotEmpty())

            // Schedule meetup with EventReadyKit
            composeRule.onNodeWithTag("plan_meetup_schedule_btn").performClick()
            assertNotNull(scheduled)
            val reminder = requireNotNull(scheduled)
            assertEquals("Friday Builders", reminder.title)
            assertTrue(reminder.readyKit != null)
            assertTrue(reminder.readyKit?.inviteFriendIds?.containsAll(listOf(friendAlice.id.toString(), friendBob.id.toString())) == true)
        } finally {
            host.close()
        }
    }

    @Test
    fun displaysTrackingDisabledNoticeWhenHistoryOptedOut() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PlanMeetupSheet(
                        host = host,
                        target = MeetupPlannerTarget(
                            title = "Friends",
                            friends = listOf(friendAlice),
                        ),
                        mutedIds = emptySet(),
                        onDismiss = {},
                        nowInstant = Instant.parse("2026-01-15T18:00:00Z"),
                        localZone = ZoneId.of("America/New_York"),
                        profilesOverride = emptyMap(),
                        historyEnabledOverride = false,
                    )
                }
            }

            composeRule.onNodeWithTag("plan_meetup_empty_history_notice").assertIsDisplayed()
        } finally {
            host.close()
        }
    }
}
