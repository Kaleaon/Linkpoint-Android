package app.linkpoint.viewer.ui

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.RingtoneManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class NotificationAlertsDndUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var nm: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
    }

    private fun createHost(prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun vipFriendImShowsLiveDndStatusRefreshesOnResumeAndOpensActiveChannelSettings() {
        val host = createHost("vip_dnd_status_ui_test")
        host.prefs.setNotificationChannelRevision(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId, 3)
        host.syncNotificationChannelRevision(BackgroundNotificationChannel.VIP_FRIEND_IM, 3)

        val vipChannelV3 = NotificationChannel(
            BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(3),
            "VIP Friend IMs",
            NotificationManager.IMPORTANCE_HIGH,
        )
        nm.createNotificationChannel(vipChannelV3)

        val testLifecycleOwner = TestLifecycleOwner()
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides testLifecycleOwner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(host = host)
                    }
                }
            }
        }

        val statusNode = composeRule.onNodeWithTag("sound_notif_vip_dnd_status")
        val settingsButton = composeRule.onNodeWithTag("sound_notif_vip_dnd_settings_button")

        val _ = statusNode.performScrollTo()
        val _ = statusNode.assertIsDisplayed()
        val _ = statusNode.assertTextContains("Off", substring = true)

        val _ = settingsButton.performScrollTo()
        val _ = settingsButton.assertIsDisplayed()
        val _ = settingsButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected Android channel settings intent", settingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("vip_friend_im_v3", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        // Simulate user enabling Override Do Not Disturb in Android settings and returning on ON_RESUME.
        vipChannelV3.setBypassDnd(true)
        nm.createNotificationChannel(vipChannelV3)
        composeRule.runOnUiThread {
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            testLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = statusNode.assertTextContains("Enabled", substring = true)
                true
            }.getOrDefault(false)
        }
        settingsButton.assertDoesNotExist()
    }

    @Test
    fun chooseToneOnDndChannelShowsRotationGuardDialogWithSettingsShortcutAndContinue() {
        val host = createHost("dnd_rotation_guard_ui_test")
        host.backgroundNotifications.ensureChannelsRegistered()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val channelId = BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(1)
        val privateImV1 = nm.getNotificationChannel(channelId)
        assertNotNull("Expected private_im_v1 channel to be registered", privateImV1)
        privateImV1!!.setBypassDnd(true)
        nm.createNotificationChannel(privateImV1)
        assertTrue(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.PRIVATE_IM))

        val chooseToneNode = composeRule.onNodeWithTag("sound_notif_private_im_choose_tone")
        val _ = chooseToneNode.performScrollTo()
        val _ = chooseToneNode.performClick()
        composeRule.waitForIdle()

        // Ringtone picker must NOT launch immediately when canBypassDnd() == true.
        assertNull(Shadows.shadowOf(app).peekNextStartedActivity())

        val dialogNode = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_dialog")
        val _ = dialogNode.assertIsDisplayed()

        // Tapping Open Channel Settings opens Android channel settings directly.
        val openSettingsNode = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_open_settings")
        val _ = openSettingsNode.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(settingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("private_im_v1", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        dialogNode.assertDoesNotExist()

        // Re-ensure simulated OS user DND override is still active before re-opening guard dialog.
        nm.getNotificationChannel(channelId)!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }
        assertTrue(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.PRIVATE_IM))

        // Re-open guard dialog and tap Continue -> launches ACTION_RINGTONE_PICKER.
        val _ = chooseToneNode.performClick()
        composeRule.waitForIdle()
        val _ = dialogNode.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_notif_dnd_rotation_guard_continue").performClick()
        composeRule.waitForIdle()
        val pickerIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected ringtone picker intent after confirming guard", pickerIntent)
        assertEquals(RingtoneManager.ACTION_RINGTONE_PICKER, pickerIntent.action)
    }

    @Test
    fun reconcilerDndReenableNoticeShowsShortcutsAndDismissesPersistedState() {
        val host = createHost("dnd_reenable_notice_ui_test")
        host.prefs.setDndOverrideLostChannelIds(
            setOf(
                BackgroundNotificationChannel.VIP_FRIEND_IM.channelId,
                Prefs.APP_UPDATES_TONE_CHANNEL_ID,
            ),
        )
        host.refreshDndOverrideLostChannels()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = host)
                }
            }
        }

        val noticeNode = composeRule.onNodeWithTag("sound_notif_dnd_reenable_notice")
        val _ = noticeNode.assertIsDisplayed()

        val vipShortcut = composeRule.onNodeWithTag("sound_notif_dnd_reenable_vip_friend_im")
        val _ = vipShortcut.assertIsDisplayed()
        val _ = vipShortcut.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(app).peekNextStartedActivity() != null
        }
        val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull(settingsIntent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("vip_friend_im_v1", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        val dismissNode = composeRule.onNodeWithTag("sound_notif_dnd_reenable_dismiss")
        val _ = dismissNode.performClick()
        composeRule.waitForIdle()
        noticeNode.assertDoesNotExist()
        assertTrue(host.prefs.dndOverrideLostChannelIds().isEmpty())
    }
}
