package app.linkpoint.viewer

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.UiSoundEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BubbleChatActivityHostResolutionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun coldLaunchKeepsHostNullShowsFallbackAndOpensMainAppWithDeepLink() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull(app.hostOrNull)

        val deepLink = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            displayName = "Alex Resident",
        )
        val launchIntent = deepLink.applyToIntent(Intent(app, BubbleChatActivity::class.java))

        val controller = Robolectric.buildActivity(BubbleChatActivity::class.java, launchIntent).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            assertNull("Cold BubbleChatActivity launch must not initialize ViewerHost", app.hostOrNull)
            val _ = composeRule.onNodeWithText(activity.getString(R.string.bubble_chat_unavailable)).assertIsDisplayed()
            val _ = composeRule.onNodeWithText(activity.getString(R.string.bubble_chat_open_in_app)).assertIsDisplayed()
            composeRule.onNodeWithTag("bubble_chat_panel").assertDoesNotExist()

            val _ = composeRule.onNodeWithText(activity.getString(R.string.bubble_chat_open_in_app)).performClick()
            composeRule.waitForIdle()

            val startedIntent = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Tapping open-in-app button must launch MainActivity", startedIntent)
            assertEquals(MainActivity::class.java.name, startedIntent.component?.className)
            assertEquals(deepLink, NotificationDeepLink.parseFromIntent(startedIntent))
            assertNull("Tapping open-in-app from cold bubble must still leave ViewerHost uninitialized", app.hostOrNull)
        } finally {
            val _ = controller.pause().stop().destroy()
        }
    }

    @Test
    fun coldLaunchWithBoundViewerServiceStaysOnFallbackWithoutInitializingHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull(app.hostOrNull)

        val serviceController = Robolectric.buildService(ViewerService::class.java).create()
        val serviceBinder = serviceController.get().onBind(null)
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, ViewerService::class.java),
            serviceBinder,
        )

        val controller = Robolectric.buildActivity(BubbleChatActivity::class.java).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            assertNull("Binding cold ViewerService must not initialize ViewerHost", app.hostOrNull)
            val _ = composeRule.onNodeWithText(activity.getString(R.string.bubble_chat_unavailable)).assertIsDisplayed()
            composeRule.onNodeWithTag("bubble_chat_panel").assertDoesNotExist()
        } finally {
            val _ = controller.pause().stop().destroy()
            val _ = serviceController.destroy()
        }
    }

    @Test
    fun warmLaunchAttachesToExistingHostRendersBubbleChatPanelAndRegistersConversation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        assertSame(warmHost, app.hostOrNull)

        val deepLink = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
            displayName = "Blair Resident",
        )
        val conversationKey = requireNotNull(BackgroundNotificationManager.conversationKeyFor(deepLink))
        val launchIntent = deepLink.applyToIntent(Intent(app, BubbleChatActivity::class.java))

        val controller = Robolectric.buildActivity(BubbleChatActivity::class.java, launchIntent).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            assertSame(warmHost, app.hostOrNull)
            val _ = composeRule.onNodeWithTag("bubble_chat_panel").assertIsDisplayed()
            composeRule.onNodeWithText(activity.getString(R.string.bubble_chat_unavailable)).assertDoesNotExist()
            assertTrue(
                "Warm BubbleChatActivity must register its active conversation as open in a bubble",
                warmHost.backgroundNotifications.isConversationOpenInBubble(conversationKey),
            )
        } finally {
            val _ = controller.pause().stop().destroy()
        }
        assertFalse(
            "Stopped BubbleChatActivity must unregister its open bubble conversation",
            warmHost.backgroundNotifications.isConversationOpenInBubble(conversationKey),
        )
    }

    @Test
    fun restartAfterHostInitializationTransitionsFromFallbackToBubbleChatPanel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull(app.hostOrNull)

        val deepLink = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = UUID.fromString("99999999-8888-7777-6666-555555555555"),
            displayName = "Casey Resident",
        )
        val conversationKey = requireNotNull(BackgroundNotificationManager.conversationKeyFor(deepLink))
        val launchIntent = deepLink.applyToIntent(Intent(app, BubbleChatActivity::class.java))

        val controller = Robolectric.buildActivity(BubbleChatActivity::class.java, launchIntent).setup()
        var initializedHost: ViewerHost? = null
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            assertNull(app.hostOrNull)
            val _ = composeRule.onNodeWithText(activity.getString(R.string.bubble_chat_unavailable)).assertIsDisplayed()
            composeRule.onNodeWithTag("bubble_chat_panel").assertDoesNotExist()

            // Simulate user opening MainActivity (which initializes ViewerHost) and returning to the bubble.
            val _ = controller.pause().stop()
            val warmHost = app.host
            initializedHost = warmHost
            val _ = controller.restart().start().resume()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            assertSame(warmHost, app.hostOrNull)
            val _ = composeRule.onNodeWithTag("bubble_chat_panel").assertIsDisplayed()
            composeRule.onNodeWithText(activity.getString(R.string.bubble_chat_unavailable)).assertDoesNotExist()
            assertTrue(
                "Restarted BubbleChatActivity must register its open bubble conversation once host is active",
                warmHost.backgroundNotifications.isConversationOpenInBubble(conversationKey),
            )
        } finally {
            val _ = controller.pause().stop().destroy()
        }
        assertFalse(
            requireNotNull(initializedHost).backgroundNotifications.isConversationOpenInBubble(conversationKey),
        )
    }

    @Test
    fun warmBubbleActivatesUiAudioSurfaceWithoutPromotingAppInForegroundAcrossMultipleBubbles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        assertFalse("MainActivity is stopped so appInForeground must start false", warmHost.appInForeground.value)
        assertFalse("No bubble is open so uiAudioSurfaceActive must start false", warmHost.uiAudioSurfaceActive.value)

        val deepLinkA = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444"),
            displayName = "Alice Resident",
        )
        val deepLinkB = NotificationDeepLink(
            destination = NotificationDestination.GROUP_CHAT,
            targetId = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444"),
            displayName = "Builders Guild",
        )

        val controllerA = Robolectric.buildActivity(
            BubbleChatActivity::class.java,
            deepLinkA.applyToIntent(Intent(app, BubbleChatActivity::class.java)),
        ).setup()
        var controllerB: org.robolectric.android.controller.ActivityController<BubbleChatActivity>? = null
        try {
            Shadows.shadowOf(controllerA.get().mainLooper).idle()
            composeRule.waitForIdle()

            assertFalse(
                "Opening a bubble while MainActivity is stopped must not promote appInForeground",
                warmHost.appInForeground.value,
            )
            assertTrue(
                "Opening a warm bubble must activate uiAudioSurfaceActive",
                warmHost.uiAudioSurfaceActive.value,
            )

            controllerB = Robolectric.buildActivity(
                BubbleChatActivity::class.java,
                deepLinkB.applyToIntent(Intent(app, BubbleChatActivity::class.java)),
            ).setup()
            Shadows.shadowOf(controllerB.get().mainLooper).idle()
            composeRule.waitForIdle()

            assertFalse(warmHost.appInForeground.value)
            assertTrue(warmHost.uiAudioSurfaceActive.value)

            // Stopping Bubble A must not silence Bubble B.
            val _ = controllerA.pause().stop().destroy()
            assertFalse(warmHost.appInForeground.value)
            assertTrue(
                "Closing one bubble must keep uiAudioSurfaceActive true while another bubble remains open",
                warmHost.uiAudioSurfaceActive.value,
            )
        } finally {
            val _ = controllerB?.pause()?.stop()?.destroy()
            if (!controllerA.get().isDestroyed) {
                val _ = controllerA.pause().stop().destroy()
            }
        }

        assertFalse(warmHost.appInForeground.value)
        assertFalse(
            "Stopping the last bubble while MainActivity is stopped must deactivate uiAudioSurfaceActive",
            warmHost.uiAudioSurfaceActive.value,
        )
    }

    @Test
    fun warmBubblePermitsUiInteractionAndChimePlaybackWhileMainActivityIsStoppedAndBlocksOnStop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Settings.System.putInt(app.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1)
        val warmHost = app.host
        warmHost.audioSettings.value = warmHost.audioSettings.value.copy(
            masterMuted = false,
            uiSoundsOn = true,
            uiSoundsVolume = 1f,
            masterVolume = 1f,
        )
        warmHost.systemAudioPolicyGate.invalidateCachedState()

        assertFalse(warmHost.appInForeground.value)
        assertFalse(warmHost.uiAudioSurfaceActive.value)
        assertFalse(
            "Backgrounded app with no open bubble must block UI interaction cues",
            warmHost.uiSounds.isInteractionAllowedByPolicy(volume = 1f, userInitiated = false),
        )
        assertFalse(
            "Backgrounded app with no open bubble must block IM chimes",
            warmHost.uiSounds.isAllowedByPolicy(UiSoundEffect.IM_RECEIVED, volume = 1f, userInitiated = false),
        )

        val deepLink = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = UUID.fromString("cccccccc-1111-2222-3333-444444444444"),
            displayName = "Dana Resident",
        )
        val controller = Robolectric.buildActivity(
            BubbleChatActivity::class.java,
            deepLink.applyToIntent(Intent(app, BubbleChatActivity::class.java)),
        ).setup()
        try {
            Shadows.shadowOf(controller.get().mainLooper).idle()
            composeRule.waitForIdle()

            assertFalse(warmHost.appInForeground.value)
            assertTrue(warmHost.uiAudioSurfaceActive.value)
            assertTrue(
                "Open warm bubble must allow UI interaction cues while MainActivity is stopped",
                warmHost.uiSounds.isInteractionAllowedByPolicy(volume = 1f, userInitiated = false),
            )
            assertTrue(
                "Open warm bubble must allow IM chime playback while MainActivity is stopped",
                warmHost.uiSounds.isAllowedByPolicy(UiSoundEffect.IM_RECEIVED, volume = 1f, userInitiated = false),
            )
        } finally {
            val _ = controller.pause().stop().destroy()
        }

        assertFalse(warmHost.uiAudioSurfaceActive.value)
        assertFalse(
            "Stopping the last bubble while MainActivity is stopped must block UI interaction cues",
            warmHost.uiSounds.isInteractionAllowedByPolicy(volume = 1f, userInitiated = false),
        )
        assertFalse(
            "Stopping the last bubble while MainActivity is stopped must block IM chimes",
            warmHost.uiSounds.isAllowedByPolicy(UiSoundEffect.IM_RECEIVED, volume = 1f, userInitiated = false),
        )
    }
}
