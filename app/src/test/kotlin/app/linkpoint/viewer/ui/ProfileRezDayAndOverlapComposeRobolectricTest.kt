package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.RezDayDate
import app.linkpoint.viewer.calendar.RezDayReminderSupport
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ProfileRezDayAndOverlapComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    private val selfId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val residentId = UUID.fromString("20000000-0000-4000-8000-000000000002")
    private val farFriendId = UUID.fromString("20000000-0000-4000-8000-000000000009")
    private val sharedGroupId = UUID.fromString("30000000-0000-4000-8000-000000000003")
    private val unsharedGroupId = UUID.fromString("40000000-0000-4000-8000-000000000004")

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        EventReminderStore.clearAllForTesting(app)
    }

    @After
    fun tearDown() {
        EventReminderStore.clearAllForTesting(app)
        seedGroups(app.host.session, emptyList())
        seedAvatarGroups(app.host.session, emptyMap())
        app.host.session.clearRecentPeople()
        seedFriends(app.host.session, emptyList())
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedGroups(session: ViewerSession, groups: List<GroupInfo>) {
        val field = ViewerSession::class.java.getDeclaredField("_groups")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<GroupInfo>>).value = groups
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedAvatarGroups(session: ViewerSession, groupsMap: Map<UUID, List<AvatarGroupEntry>>) {
        val field = ViewerSession::class.java.getDeclaredField("_avatarGroups")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Map<UUID, List<AvatarGroupEntry>>>).value = groupsMap
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedFriends(session: ViewerSession, friends: List<Friend>) {
        val field = ViewerSession::class.java.getDeclaredField("_friends")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<Friend>>).value = friends
    }

    @Test
    fun profileScreenShowsRezDayToggleMutualGroupsPinnedAndEncounterBadge() {
        val nowMs = System.currentTimeMillis()
        seedGroups(
            app.host.session,
            listOf(GroupInfo(id = sharedGroupId, name = "Builders Guild", acceptNotices = true)),
        )
        seedAvatarGroups(
            app.host.session,
            mapOf(
                residentId to listOf(
                    AvatarGroupEntry(groupId = unsharedGroupId, groupName = "Solo Flyers"),
                    AvatarGroupEntry(groupId = sharedGroupId, groupName = "Builders Guild"),
                ),
            ),
        )
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(
                    id = residentId,
                    name = "Alex Resident",
                    source = RecentInteractionSource.NEARBY,
                    lastSeenAtMs = nowMs - 120_000L,
                    lastRegionName = "Sandbox Plaza",
                    encounterCount = 4,
                ),
            ),
        )

        val profile = AvatarProfile(
            id = residentId,
            about = "Builder and explorer",
            bornOn = "02/29/2016",
            partnerId = null,
            profileUrl = "",
            flags = ProfileFlagBits.ALLOW_PUBLISH,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                ProfileScreen(
                    host = app.host,
                    targetId = residentId,
                    targetName = "Alex Resident",
                    selfIdOverride = selfId,
                    loadProfile = { profile },
                    loadPicks = { emptyList() },
                )
            }
        }
        composeRule.waitForIdle()

        // Encounter badge & shared groups count badge visible on non-self profile
        composeRule.onNodeWithTag("profile_shared_groups_badge")
            .assertIsDisplayed()
            .assertTextContains("1 shared group", substring = true)
        composeRule.onNodeWithTag("profile_encounter_badge")
            .assertIsDisplayed()
            .assertTextContains("Sandbox Plaza", substring = true)
            .assertTextContains("4", substring = true)

        // Mutual group pinned first at index 0 with Shared badge
        composeRule.onNodeWithTag("profile_group_badge_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Builders Guild", substring = true)))
        composeRule.onNodeWithTag("profile_group_shared_badge_0")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("profile_group_badge_1")
            .assert(hasAnyDescendant(hasText("Solo Flyers", substring = true)))
        composeRule.onNodeWithTag("profile_group_shared_badge_1")
            .assertDoesNotExist()

        // Rez-day countdown and Remind toggle
        composeRule.onNodeWithTag("profile_rez_day_countdown")
            .performScrollTo()
            .assertIsDisplayed()
        val remindToggle = composeRule.onNodeWithTag("profile_rez_day_remind_toggle")
        remindToggle
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Tap Remind -> schedules annual grid-scoped reminder with IM SLURL
        remindToggle.performClick()
        composeRule.waitForIdle()

        val activeScope = app.host.activeGridCacheKey.value
        val expectedId = RezDayReminderSupport.reminderId(residentId, activeScope)
        val scheduled = EventReminderStore.findById(app, expectedId)
        assertNotNull(scheduled)
        assertEquals("secondlife:///app/agent/$residentId/im", scheduled!!.slurl)
        assertTrue(scheduled.recurrenceIntervalMs > 0L)
        assertEquals(RezDayReminderSupport.normalizeGridScope(activeScope), scheduled.gridScope)
        // Grid isolation: another grid scope sees nothing
        assertTrue(EventReminderStore.loadForGrid(app, "other-grid.example").isEmpty())

        // Tap again -> cancels cleanly
        remindToggle
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Rez day reminder set", substring = true)
            .performClick()
        composeRule.waitForIdle()
        assertNull(EventReminderStore.findById(app, expectedId))
    }

    @Test
    fun profileScreenHidesRezDayToggleWhenBornOnBlankOrUnparseable() {
        val profile = AvatarProfile(
            id = residentId,
            about = "Mystery resident",
            bornOn = "invalid-date",
            partnerId = null,
            profileUrl = "",
            flags = 0L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                ProfileScreen(
                    host = app.host,
                    targetId = residentId,
                    targetName = "Mystery",
                    selfIdOverride = selfId,
                    loadProfile = { profile },
                    loadPicks = { emptyList() },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_card_rezzed").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("profile_rez_day_remind_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_rez_day_countdown").assertDoesNotExist()
    }

    @Test
    fun profileAboutHeaderTogglesRezDayReminderAndHidesWhenUnparseable() {
        val validProfile = AvatarProfile(
            id = residentId,
            about = "",
            bornOn = "2020-05-10",
            partnerId = null,
            profileUrl = "",
            flags = 0L,
        )
        val statuses = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                ProfileAboutHeader(
                    host = app.host,
                    profile = validProfile,
                    resolvedTitle = "Alex Resident",
                    partnerName = null,
                    residentId = residentId,
                    onStatus = { msg, _ -> statuses.add(msg) },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_about_rez_day_countdown").assertIsDisplayed()
        val toggle = composeRule.onNodeWithTag("profile_about_rez_day_remind_toggle")
        toggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        toggle.performClick()
        composeRule.waitForIdle()
        val expectedId = RezDayReminderSupport.reminderId(residentId, app.host.activeGridCacheKey.value)
        assertNotNull(EventReminderStore.findById(app, expectedId))
        assertFalse(statuses.isEmpty())

        toggle.performClick()
        composeRule.waitForIdle()
        assertNull(EventReminderStore.findById(app, expectedId))
    }

    @Test
    fun friendsScreenShowsSevenDayUpcomingRezDayBadgeForMatchingGridOnly() {
        val nowMs = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val inThreeDays = today.plusDays(3)
        val inTenDays = today.plusDays(10)
        val activeScope = app.host.activeGridCacheKey.value

        val nearReminder = RezDayReminderSupport.buildRezDayReminder(
            residentId = residentId,
            rezDay = RezDayDate(month = inThreeDays.monthValue, dayOfMonth = inThreeDays.dayOfMonth),
            gridScope = activeScope,
            title = "Alex’s Rez Day",
            nowMs = nowMs,
            zoneId = zone,
        )
        val farReminder = RezDayReminderSupport.buildRezDayReminder(
            residentId = farFriendId,
            rezDay = RezDayDate(month = inTenDays.monthValue, dayOfMonth = inTenDays.dayOfMonth),
            gridScope = activeScope,
            title = "Jordan’s Rez Day",
            nowMs = nowMs,
            zoneId = zone,
        )
        val _ = EventReminderScheduler.scheduleReminder(app, nearReminder, nowMs = nowMs)
        val _ = EventReminderScheduler.scheduleReminder(app, farReminder, nowMs = nowMs)

        seedFriends(
            app.host.session,
            listOf(
                Friend(id = residentId, name = "Alex Resident", rightsGiven = 0, rightsHas = 0, online = true),
                Friend(id = farFriendId, name = "Jordan Resident", rightsGiven = 0, rightsHas = 0, online = true),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                FriendsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("friend_rez_day_badge_$residentId")
            .assertIsDisplayed()
            .assertTextContains("3", substring = true)
        composeRule.onNodeWithTag("friend_rez_day_badge_$farFriendId")
            .assertDoesNotExist()
    }

    @Test
    fun groupsTabContentPinsSharedGroupAndRendersSharedBadge() {
        seedGroups(
            app.host.session,
            listOf(GroupInfo(id = sharedGroupId, name = "Builders Guild", acceptNotices = true)),
        )
        val publicGroups = listOf(
            AvatarGroupEntry(groupId = unsharedGroupId, groupName = "Solo Flyers"),
            AvatarGroupEntry(groupId = sharedGroupId, groupName = "Builders Guild"),
        )
        val dialogState = ProfileExtrasDialogState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                androidx.compose.foundation.layout.Column {
                    dialogState.GroupsTabContent(
                        host = app.host,
                        id = residentId,
                        isOwnProfile = false,
                        isConnected = true,
                        publicGroups = publicGroups,
                        loadingLabel = "Loading",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_group_shared_badge_$sharedGroupId")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("profile_group_shared_badge_$unsharedGroupId")
            .assertDoesNotExist()
    }
}
