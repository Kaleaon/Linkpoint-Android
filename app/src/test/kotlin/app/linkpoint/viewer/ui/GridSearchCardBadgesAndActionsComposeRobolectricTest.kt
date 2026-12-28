package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirClassifiedResult
import app.linkpoint.core.model.DirEventResult
import app.linkpoint.core.model.DirGroupResult
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GridSearchCardBadgesAndActionsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setConnectionState(app.host.session, ConnectionState.DISCONNECTED)
        seedGroups(app.host.session, emptyList())
        seedGridSearchState(app.host.session, GridSearchState())
        app.host.groupTarget.value = null
        app.host.dismissProfile()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedGroups(session: ViewerSession, groups: List<GroupInfo>) {
        val field = ViewerSession::class.java.getDeclaredField("_groups")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<GroupInfo>>).value = groups
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedGridSearchState(session: ViewerSession, state: GridSearchState) {
        val field = ViewerSession::class.java.getDeclaredField("_gridSearch")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<GridSearchState>).value = state
    }

    @Test
    fun searchResultCardRendersWrappingBadgesSlotOnNarrowViewportWithAccessibleButtons() {
        var primaryClicks = 0
        var secondaryClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(360.dp)) {
                    SearchResultCard(
                        title = "Linkpoint Builders Guild",
                        subtitle = "428 members",
                        badges = {
                            ThemedStatusBadge(
                                label = "Member",
                                tone = StatusBadgeTone.POSITIVE,
                                stateDescriptionText = "Member",
                            )
                            ThemedStatusBadge(
                                label = "Auto-renew",
                                tone = StatusBadgeTone.PRIMARY,
                                stateDescriptionText = "Auto-renew",
                            )
                        },
                        actionLabel = "Details",
                        onAction = { primaryClicks++ },
                        secondaryActionLabel = "Group Chat",
                        onSecondaryAction = { secondaryClicks++ },
                        secondaryActionTestTag = "test_group_chat_btn",
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("grid_search_result_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Linkpoint Builders Guild").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("428 members").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Member").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Auto-renew").assertIsDisplayed()

        val chatBtn = composeRule.onNodeWithTag("test_group_chat_btn")
        val _ = chatBtn.assertIsDisplayed()
        val _ = chatBtn.assertHeightIsAtLeast(48.dp)
        val _ = chatBtn.performClick()

        val detailsBtn = composeRule.onNodeWithText("Details")
        val _ = detailsBtn.assertIsDisplayed()
        val _ = detailsBtn.assertHeightIsAtLeast(48.dp)
        val _ = detailsBtn.performClick()

        assertEquals(1, secondaryClicks)
        assertEquals(1, primaryClicks)
    }

    @Test
    fun resolveEventTimingBadgeUsesSecondLifeTimeZoneWindows() {
        // 2026-12-26T20:00:00Z == 2026-12-26T12:00:00 America/Los_Angeles (SLT)
        val nowInstant = Instant.parse("2026-12-26T20:00:00Z")
        val fixedClock = Clock.fixed(nowInstant, ZoneOffset.UTC)

        assertNull(resolveEventTimingBadge(0L, fixedClock))
        assertNull(resolveEventTimingBadge(nowInstant.epochSecond - 7201L, fixedClock))
        assertEquals(EventTimingBadge.LIVE_NOW, resolveEventTimingBadge(nowInstant.epochSecond - 1800L, fixedClock))
        assertEquals(EventTimingBadge.LIVE_NOW, resolveEventTimingBadge(nowInstant.epochSecond, fixedClock))
        assertEquals(EventTimingBadge.STARTING_SOON, resolveEventTimingBadge(nowInstant.epochSecond + 1800L, fixedClock))
        assertEquals(EventTimingBadge.TODAY, resolveEventTimingBadge(nowInstant.epochSecond + 4L * 3600L, fixedClock))
        assertEquals(EventTimingBadge.TOMORROW, resolveEventTimingBadge(nowInstant.epochSecond + 24L * 3600L, fixedClock))
        assertNull(resolveEventTimingBadge(nowInstant.epochSecond + 72L * 3600L, fixedClock))
    }

    @Test
    fun formatClassifiedCardSubtitleIncludesFormattedCreationAndExpirationDates() {
        val createdEpoch = Instant.parse("2026-12-20T18:00:00Z").epochSecond
        val expiresEpoch = Instant.parse("2026-12-27T18:00:00Z").epochSecond
        val classified = DirClassifiedResult(
            classifiedId = UUID.randomUUID(),
            name = "Custom Mesh Avatars",
            creationDate = createdEpoch,
            expirationDate = expiresEpoch,
            priceForListing = 150,
            classifiedFlags = 0x22,
        )

        val formatted = formatClassifiedCardSubtitle(
            classified = classified,
            listingFeeText = "Listing fee: L$150",
            createdTemplate = { "Created $it" },
            expiresTemplate = { "Expires $it" },
            locale = Locale.ENGLISH,
        )
        assertEquals("Listing fee: L$150 · Created Dec 20, 2026 · Expires Dec 27, 2026", formatted)

        val noDates = formatClassifiedCardSubtitle(
            classified = classified.copy(creationDate = 0L, expirationDate = 0L),
            listingFeeText = "Listing fee: L$150",
            createdTemplate = { "Created $it" },
            expiresTemplate = { "Expires $it" },
            locale = Locale.ENGLISH,
        )
        assertEquals("Listing fee: L$150", noDates)
    }

    @Test
    fun eventsTabRendersMaturityBadgeAndDirectHostProfileActionOnlyWhenOwnerPresent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hostId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val nowSec = Instant.now().epochSecond
        val withHost = DirEventResult(
            ownerId = hostId,
            name = "Acoustic Sunset",
            eventId = 101L,
            date = "Today 12:30 PM SLT",
            unixTime = nowSec + 1200L,
            eventFlags = 0x01L, // Moderate
        )
        val withoutHost = DirEventResult(
            ownerId = Messages.NULL_UUID,
            name = "Anonymous Expo",
            eventId = 102L,
            date = "Tomorrow 6:00 PM SLT",
            unixTime = 0L,
            eventFlags = 0x02L, // Adult
        )
        setConnectionState(app.host.session, ConnectionState.CONNECTED)
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.EVENTS,
                hasSearched = true,
                events = listOf(withHost, withoutHost),
            ),
        )

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "events")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("grid_search_event_maturity_badge_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_event_timing_badge_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_results_list")
            .performScrollToNode(hasTestTag("grid_search_event_maturity_badge_102"))
        val _ = composeRule.onNodeWithTag("grid_search_event_maturity_badge_102").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_search_event_timing_badge_102").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_event_row_host_profile_102").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("grid_search_results_list")
            .performScrollToNode(hasTestTag("grid_search_event_row_host_profile_101"))
        val hostProfileBtn = composeRule.onNodeWithTag("grid_search_event_row_host_profile_101")
        val _ = hostProfileBtn.assertIsDisplayed()
        val _ = hostProfileBtn.assertHeightIsAtLeast(48.dp)
        val _ = hostProfileBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(hostId, app.host.profileTarget.value?.first)
    }

    @Test
    fun groupsTabRendersMemberBadgeAndDispatchesDirectGroupChatWhenConnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val joinedGroupId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val otherGroupId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        setConnectionState(app.host.session, ConnectionState.CONNECTED)
        seedGroups(
            app.host.session,
            listOf(GroupInfo(id = joinedGroupId, name = "Linkpoint Builders Guild", acceptNotices = true, powers = 0L)),
        )
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.GROUPS,
                hasSearched = true,
                groups = listOf(
                    DirGroupResult(joinedGroupId, "Linkpoint Builders Guild", 428, 1f),
                    DirGroupResult(otherGroupId, "Second Life Jazz Lounge", 1240, 2f),
                ),
            ),
        )

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "groups")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("grid_search_group_member_badge_$joinedGroupId").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_search_group_member_badge_$otherGroupId").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_group_row_chat_$otherGroupId").assertDoesNotExist()

        val groupChatBtn = composeRule.onNodeWithTag("grid_search_group_row_chat_$joinedGroupId")
        val _ = groupChatBtn.assertIsDisplayed()
        val _ = groupChatBtn.assertHeightIsAtLeast(48.dp)
        val _ = groupChatBtn.assertIsEnabled()
        val _ = groupChatBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(joinedGroupId to "Linkpoint Builders Guild", app.host.groupTarget.value)
    }

    @Test
    fun groupsTabDisablesDirectGroupChatWhenDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val joinedGroupId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")
        setConnectionState(app.host.session, ConnectionState.DISCONNECTED)
        seedGroups(
            app.host.session,
            listOf(GroupInfo(id = joinedGroupId, name = "Offline Guild", acceptNotices = true, powers = 0L)),
        )
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.GROUPS,
                hasSearched = true,
                groups = listOf(DirGroupResult(joinedGroupId, "Offline Guild", 42, 1f)),
            ),
        )

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "groups")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host = app.host)
            }
        }

        val groupChatBtn = composeRule.onNodeWithTag("grid_search_group_row_chat_$joinedGroupId")
        val _ = groupChatBtn.assertIsDisplayed()
        val _ = groupChatBtn.assertIsNotEnabled()
        assertNull(app.host.groupTarget.value)
    }

    @Test
    fun classifiedsTabRendersDecodedFlagBadgesAndFormattedDates() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val classifiedId = UUID.fromString("eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee")
        val createdEpoch = Instant.parse("2026-12-20T18:00:00Z").epochSecond
        val expiresEpoch = Instant.parse("2026-12-27T18:00:00Z").epochSecond
        setConnectionState(app.host.session, ConnectionState.CONNECTED)
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.CLASSIFIEDS,
                hasSearched = true,
                classifieds = listOf(
                    DirClassifiedResult(
                        classifiedId = classifiedId,
                        name = "Skyline Apparel",
                        creationDate = createdEpoch,
                        expirationDate = expiresEpoch,
                        priceForListing = 500,
                        classifiedFlags = 0x22, // Mature + Auto-renew
                    ),
                ),
            ),
        )

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "classifieds")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithText("Skyline Apparel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_classified_maturity_badge_$classifiedId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_classified_auto_renew_badge_$classifiedId").assertIsDisplayed()
    }
}
