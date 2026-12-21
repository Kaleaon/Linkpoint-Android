package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
class MoreNoticesDrawerRoutingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun seedNotifications(
        session: ViewerSession,
        records: List<NotificationRecord>,
    ) {
        val notifField = ViewerSession::class.java.getDeclaredField("_notifications")
        notifField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val notifFlow = notifField.get(session) as MutableStateFlow<List<NotificationRecord>>
        notifFlow.value = records
    }

    @Test
    fun tappingMoreItemNoticesOpensFullScreenNoticesAndPreservesUnreadStateOnBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closeNotificationDrawer()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "im")
        val _ = host.session.recordMissedVoiceCall(
            IncomingVoiceCall(
                callId = "call-1",
                sessionId = UUID.randomUUID(),
                callerId = UUID.randomUUID(),
                callerName = "Marcus Chen",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                    val drawerOpen by host.notificationDrawerOpen.collectAsState()
                    if (drawerOpen) {
                        NotificationCenterDrawer(
                            host = host,
                            onDismiss = host::closeNotificationDrawer,
                        )
                    }
                }
            }
        }

        val _ = composeRule
            .onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_notices"))
        val _ = composeRule
            .onNodeWithTag("more_item_notices_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("more_item_notices")
            .assertTextContains("1")
        val _ = composeRule.onNodeWithTag("more_item_notices").performClick()
        composeRule.waitForIdle()

        assertFalse("Tapping More > Notices must open full-screen NoticesScreen instead of modal drawer", host.notificationDrawerOpen.value)
        assertEquals("NOTICES", host.activeMoreSubscreen.value)
        val _ = composeRule.onNodeWithTag("notices_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notices_summary_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notices_unread_count").assertTextContains("1", substring = true)
        val _ = composeRule.onNodeWithTag("notices_total_count").assertTextContains("1", substring = true)
        val _ = composeRule.onNodeWithTag("notification_mark_all_read").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notification_clear_read").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notification_dnd_row").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("notification_center_drawer").assertDoesNotExist()

        // Navigating back must return to More without auto-clearing unread state.
        val _ = composeRule.onNodeWithTag("more_back_button").performClick()
        composeRule.waitForIdle()

        assertEquals(null, host.activeMoreSubscreen.value)
        assertEquals(1, host.session.unreadNotificationCount.value)
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()
    }

    @Test
    fun programmaticPendingMoreNavigationToNoticesOpensNoticesScreenAndKeepsSubscreenActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.closeNotificationDrawer()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = host)
                    val drawerOpen by host.notificationDrawerOpen.collectAsState()
                    if (drawerOpen) {
                        NotificationCenterDrawer(
                            host = host,
                            onDismiss = host::closeNotificationDrawer,
                        )
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            host.pendingMoreNavigation.value = 42L to "NOTICES"
        }
        composeRule.waitForIdle()

        assertFalse("Programmatic NOTICES navigation must open NoticesScreen rather than drawer", host.notificationDrawerOpen.value)
        assertEquals("NOTICES", host.activeMoreSubscreen.value)
        assertEquals(
            ScreenSubViewRegistry.SCREEN_NOTICES,
            resolveSubViewKey(NavDestination.MORE, host.activeMoreSubscreen.value, null, null),
        )
        val _ = composeRule.onNodeWithTag("notices_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("notification_center_drawer").assertDoesNotExist()
        assertEquals(null, host.pendingMoreNavigation.value)
    }

    @Test
    fun noticesScreenSubViewSwitchingFiltersCardsAndMarkAllReadClearsNewBadges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "im")

        seedNotifications(
            host.session,
            listOf(
                NotificationRecord(
                    id = "group-1",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Builder Club Meetup",
                    body = "Starts at 6 PM SLT.",
                    timestampMs = 1_700_000_000_003L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "link-1",
                    category = NotificationCategory.LINKS,
                    kind = NotificationKind.WEB_LINK,
                    title = "Event Schedule Link",
                    body = "Open schedule",
                    url = "https://example.com/schedule",
                    host = "example.com",
                    timestampMs = 1_700_000_000_002L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "sys-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Restart",
                    body = "Region restarting in 5 minutes.",
                    timestampMs = 1_700_000_000_001L,
                    status = NotificationStatus.UNREAD,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NoticesScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Summary counts reflect all 3 unread / 3 total items.
        val _ = composeRule.onNodeWithTag("notices_unread_count").assertTextContains("3", substring = true)
        val _ = composeRule.onNodeWithTag("notices_total_count").assertTextContains("3", substring = true)

        // IM sub-view shows ACTIONABLE and LINKS cards with NEW badges, and hides ALERTS.
        val _ = composeRule.onNodeWithText("Builder Club Meetup").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_new_badge_group-1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Event Schedule Link").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_new_badge_link-1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Region Restart").assertDoesNotExist()

        // Switching to SYSTEM sub-view immediately filters to ALERTS with severity accent and NEW badge.
        composeRule.runOnUiThread {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_NOTICES, "system")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Region Restart").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_severity_accent_sys-1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_new_badge_sys-1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Builder Club Meetup").assertDoesNotExist()

        // Tapping MARK ALL READ clears unread count and removes NEW badges.
        val _ = composeRule.onNodeWithTag("notification_mark_all_read").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notices_unread_count").assertTextContains("0", substring = true)
        composeRule.onNodeWithTag("notification_new_badge_sys-1", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun notificationCenterDrawerReusesSummaryNewBadgeAndSupportsOpenFullScreenAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var fullScreenClicks = 0

        seedNotifications(
            host.session,
            listOf(
                NotificationRecord(
                    id = "drawer-alert-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Parcel Broadcast",
                    body = "Live DJ set starting soon.",
                    timestampMs = 1_700_000_000_010L,
                    status = NotificationStatus.UNREAD,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotificationCenterDrawer(
                    host = host,
                    onDismiss = {},
                    onOpenFullScreen = { fullScreenClicks++ },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notification_center_drawer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notices_summary_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_new_badge_drawer-alert-1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_severity_accent_drawer-alert-1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_drawer_open_full_screen")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, fullScreenClicks)
    }

    @Test
    fun resolveNotificationAlertSeverityAndSubViewFilterCoverAllCategories() {
        val criticalAlert = NotificationRecord(
            id = "a1",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.MISSED_VOICE_CALL,
            title = "Missed Call",
            timestampMs = 1L,
        )
        val warningAlert = NotificationRecord(
            id = "a2",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Notice",
            timestampMs = 2L,
        )
        val infoAlert = NotificationRecord(
            id = "a3",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.FRIEND_PRESENCE,
            title = "Friend Online",
            timestampMs = 3L,
        )
        val linkNotice = NotificationRecord(
            id = "l1",
            category = NotificationCategory.LINKS,
            kind = NotificationKind.WEB_LINK,
            title = "External URL",
            timestampMs = 4L,
        )
        val actionableNotice = NotificationRecord(
            id = "g1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.GROUP_NOTICE,
            title = "Group Update",
            timestampMs = 5L,
        )

        assertEquals(NotificationAlertSeverity.CRITICAL, resolveNotificationAlertSeverity(criticalAlert))
        assertEquals(NotificationAlertSeverity.WARNING, resolveNotificationAlertSeverity(warningAlert))
        assertEquals(NotificationAlertSeverity.INFO, resolveNotificationAlertSeverity(infoAlert))
        assertEquals(null, resolveNotificationAlertSeverity(linkNotice))
        assertEquals(null, resolveNotificationAlertSeverity(actionableNotice))

        val all = listOf(criticalAlert, warningAlert, infoAlert, linkNotice, actionableNotice)
        assertEquals(listOf("l1", "g1"), filterNoticesForSubView(all, "im").map { it.id })
        assertEquals(listOf("l1", "g1"), filterNoticesForSubView(all, null).map { it.id })
        assertEquals(listOf("a1", "a2", "a3"), filterNoticesForSubView(all, "system").map { it.id })
    }
}
