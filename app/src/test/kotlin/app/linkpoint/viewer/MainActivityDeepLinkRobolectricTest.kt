package app.linkpoint.viewer

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.ui.PeopleHubTab
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.widgets.PresenceWidgetDeepLink
import app.linkpoint.viewer.widgets.PresenceWidgetDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MainActivityDeepLinkRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun mainActivityLaunchesWithTestLinkpointAppAndBindsHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity ->
                assertTrue(activity.application is TestLinkpointApp)
                assertNotNull(app.host)
                assertNotNull(app.bugReporter)
            }
        }
    }

    @Test
    fun actionViewSecondLifeSlurlRoutesPendingLoginDestination() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val launchIntent = Intent(app, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("secondlife://Ahern/128/64/25")
        }

        ActivityScenario.launch<MainActivity>(launchIntent).use {
            assertEquals("uri:Ahern&128&64&25", Prefs(app).startLocation)
        }
    }

    @Test
    fun actionViewMapsSecondLifeHttpsUrlRoutesPendingLoginDestination() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val launchIntent = Intent(app, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("https://maps.secondlife.com/secondlife/Morris/200/150/30")
        }

        ActivityScenario.launch<MainActivity>(launchIntent).use {
            assertEquals("uri:Morris&200&150&30", Prefs(app).startLocation)
        }
    }

    @Test
    fun presenceWidgetDeepLinkPeopleSelectsFriendsTabAndNavigatesToPeople() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val widgetIntent = PresenceWidgetDeepLink.createLaunchIntent(app, PresenceWidgetDestination.PEOPLE)

        ActivityScenario.launch<MainActivity>(widgetIntent).use {
            assertEquals("PEOPLE", app.host.pendingTabNavigation.value?.second)
            assertEquals(PeopleHubTab.FRIENDS, app.host.peopleHubTab.value)
        }
    }

    @Test
    fun onNewIntentVoiceUiActionRoutesToWorldTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            val _ = controller.setup()
            val voiceIntent = Intent(app, MainActivity::class.java).apply {
                action = VoiceCallNotifications.ACTION_OPEN_VOICE_UI
            }
            val _ = controller.newIntent(voiceIntent)
            assertEquals("WORLD", app.host.pendingTabNavigation.value?.second)
        }
    }

    @Test
    fun mainActivitySkipsNotificationPermissionPromptWhenAlreadyGranted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity ->
                assertNull(
                    "MainActivity must not launch a permission dialog when POST_NOTIFICATIONS is granted",
                    Shadows.shadowOf(activity).nextStartedActivity,
                )
            }
        }
    }

    @Test
    fun offlineScheduledNoticeReminderIntentRoutesToTargetGroupNotices() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("12345678-1111-2222-3333-444444444444")
        val notice = ScheduledGroupNotice(
            id = "notice-1",
            accountScope = "agni:alice resident",
            groupId = groupId.toString(),
            groupName = "Builders Guild",
            subject = "Meeting in 10m",
            body = "Meet at sandbox",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            status = ScheduledNoticeStatus.DUE_OFFLINE,
            lastError = null,
            createdAtMs = 1_000L,
            sentAtMs = null,
        )
        val reminderIntent = ScheduledGroupNoticeCoordinator.buildOfflineReminderLaunchIntent(
            context = app,
            notice = notice,
            shouldRedact = false,
        )

        ActivityScenario.launch<MainActivity>(reminderIntent).use { scenario ->
            assertEquals(groupId, app.host.pendingGroupNoticesNavigation.value?.second)
            assertEquals("MORE", app.host.pendingTabNavigation.value?.second)
            assertEquals("GROUPS", app.host.pendingMoreNavigation.value?.second)
            assertEquals(groupId, app.host.groupNoticeTarget.value)
            assertEquals(groupId, app.host.groupTarget.value?.first)
            assertEquals("Builders Guild", app.host.groupTarget.value?.second)
            scenario.onActivity { activity ->
                assertTrue(!activity.intent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_GROUP_ID))
                assertTrue(!activity.intent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_ID))
            }
        }
    }

    @Test
    fun offlineScheduledNoticeLegacyExtrasFallbackRoutesToTargetGroupNotices() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("87654321-1111-2222-3333-444444444444")
        val legacyIntent = Intent(app, MainActivity::class.java).apply {
            putExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_GROUP_ID, groupId.toString())
            putExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_ID, "notice-legacy")
        }

        ActivityScenario.launch<MainActivity>(legacyIntent).use { scenario ->
            assertEquals(groupId, app.host.pendingGroupNoticesNavigation.value?.second)
            assertEquals("MORE", app.host.pendingTabNavigation.value?.second)
            assertEquals("GROUPS", app.host.pendingMoreNavigation.value?.second)
            assertEquals(groupId, app.host.groupNoticeTarget.value)
            assertEquals(groupId, app.host.groupTarget.value?.first)
            scenario.onActivity { activity ->
                assertTrue(!activity.intent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_GROUP_ID))
                assertTrue(!activity.intent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_ID))
            }
        }
    }

    @Test
    fun onNewIntentOfflineScheduledNoticeRoutesToGroupNoticesAndClearsExtras() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("fedcba98-1111-2222-3333-444444444444")
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            val _ = controller.setup()
            val warmIntent = Intent(app, MainActivity::class.java).apply {
                putExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_GROUP_ID, groupId.toString())
                putExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_ID, "notice-warm")
            }
            val _ = controller.newIntent(warmIntent)
            assertEquals(groupId, app.host.pendingGroupNoticesNavigation.value?.second)
            assertEquals("MORE", app.host.pendingTabNavigation.value?.second)
            assertEquals("GROUPS", app.host.pendingMoreNavigation.value?.second)
            assertTrue(!controller.get().intent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_GROUP_ID))
            assertTrue(!controller.get().intent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_ID))
        }
    }
}
