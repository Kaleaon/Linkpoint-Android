package app.linkpoint.viewer

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.SoftKeyEntry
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
import app.linkpoint.feature.social.R as FeatureSocialR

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
            val _ = composeRule.onNodeWithText(activity.getString(FeatureSocialR.string.bubble_chat_open_in_app)).assertIsDisplayed()
            composeRule.onNodeWithTag("bubble_chat_panel").assertDoesNotExist()

            val _ = composeRule.onNodeWithText(activity.getString(FeatureSocialR.string.bubble_chat_open_in_app)).performClick()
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

    @Test
    fun coldLaunchIgnoresInterceptedSoftKeysAndKeepsHostNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull(app.hostOrNull)

        val controller = Robolectric.buildActivity(BubbleChatActivity::class.java).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            val callback = requireNotNull(activity.window.callback)
            assertFalse(
                "Cold BubbleChatActivity must not consume KEYCODE_SOFT_LEFT",
                callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)),
            )
            assertFalse(
                "Cold BubbleChatActivity must not consume KEYCODE_MENU",
                callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU)),
            )
            assertFalse(
                "Cold BubbleChatActivity must not consume KEYCODE_SOFT_RIGHT",
                callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)),
            )
            assertNull("Dispatching soft keys on cold bubble must leave ViewerHost null", app.hostOrNull)
            val _ = composeRule.onNodeWithText(activity.getString(R.string.bubble_chat_unavailable)).assertIsDisplayed()
        } finally {
            val _ = controller.pause().stop().destroy()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun warmBubbleProvidesKeypadAndInputLocalsForComposerFocusAndKeypadOverride() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        val peerId = UUID.fromString("dddddddd-1111-2222-3333-444444444444")
        warmHost.chatSentHistory.clearAll()
        warmHost.chatSentHistory.record(ChatDraftKey.Im(peerId), "Previous bubble message")
        warmHost.setKeypadModeOverride(KeypadModeOverride.FORCE_ON)

        val deepLink = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = peerId,
            displayName = "Morgan Resident",
        )
        val controller = Robolectric.buildActivity(
            BubbleChatActivity::class.java,
            deepLink.applyToIntent(Intent(app, BubbleChatActivity::class.java)),
        ).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            val composer = composeRule.onNode(hasSetTextAction())
            val _ = composer.performClick()
            composeRule.waitForIdle()

            assertTrue(
                "Focusing composer in warm bubble must update LocalWorldInputController textInputFocused",
                warmHost.worldInput.textInputFocused,
            )
            assertTrue(
                "Focusing composer in warm bubble must update LocalSoftKeyRegistry textInputFocused",
                warmHost.softKeyHost.isTextInputFocused.value,
            )

            // With KeypadModeOverride.FORCE_ON, LocalKeypadMode is active so DPAD_UP does not recall sent history.
            val _ = composer.performKeyInput { pressKey(Key.DirectionUp) }
            composeRule.waitForIdle()
            val _ = composer.assertTextContains("")

            // Switching to FORCE_OFF disables keypad mode so DPAD_UP recalls the recorded IM history line.
            warmHost.setKeypadModeOverride(KeypadModeOverride.FORCE_OFF)
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()
            val _ = composer.performClick()
            composeRule.waitForIdle()
            val _ = composer.performKeyInput { pressKey(Key.DirectionUp) }
            composeRule.waitForIdle()
            val _ = composer.assertTextContains("Previous bubble message")
        } finally {
            warmHost.setKeypadModeOverride(KeypadModeOverride.AUTO)
            warmHost.chatSentHistory.clearAll()
            val _ = controller.pause().stop().destroy()
        }
    }

    @Test
    fun warmBubbleInterceptsSoftKeysWithTextInputAndImeGuardsWithoutForwardingWorldMovement() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        val entryId = "bubble_soft_key_test"
        var leftCount = 0
        var rightCount = 0

        val deepLink = NotificationDeepLink(
            destination = NotificationDestination.PRIVATE_IM,
            targetId = UUID.fromString("eeeeeeee-1111-2222-3333-444444444444"),
            displayName = "Quinn Resident",
        )
        val controller = Robolectric.buildActivity(
            BubbleChatActivity::class.java,
            deepLink.applyToIntent(Intent(app, BubbleChatActivity::class.java)),
        ).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            warmHost.softKeyHost.pushOrUpdate(
                SoftKeyEntry(
                    id = entryId,
                    left = SoftKeyAction("Options", allowDuringTextInput = false) { leftCount++ },
                    right = SoftKeyAction("Close", allowDuringTextInput = true) { rightCount++ },
                ),
            )

            val callback = requireNotNull(activity.window.callback)

            // Unfocused with hidden IME: left, menu, and right soft keys all dispatch.
            assertTrue(callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)))
            assertTrue(callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU)))
            assertTrue(callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
            assertEquals(2, leftCount)
            assertEquals(1, rightCount)

            // With text input focused (IME hidden): opted-out left soft key is blocked; opted-in right still dispatches.
            val _ = composeRule.onNode(hasSetTextAction()).performClick()
            composeRule.waitForIdle()
            assertTrue(warmHost.worldInput.textInputFocused)
            assertFalse(callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)))
            assertTrue(callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
            assertEquals(2, leftCount)
            assertEquals(2, rightCount)

            // With software IME visible on the window decor view: even opted-in right soft key is blocked.
            val imeVisibleInsets = WindowInsetsCompat.Builder()
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            activity.rootWindowInsetsProvider = { imeVisibleInsets }
            assertFalse(callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT)))
            assertFalse(callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT)))
            assertEquals(2, leftCount)
            assertEquals(2, rightCount)

            // Clear IME and verify 3D movement keys are NOT forwarded to worldInput.
            val imeHiddenInsets = WindowInsetsCompat.Builder()
                .setVisible(WindowInsetsCompat.Type.ime(), false)
                .build()
            activity.rootWindowInsetsProvider = { imeHiddenInsets }
            warmHost.worldInput.worldActive = true
            warmHost.worldInput.viewportFocused = true
            warmHost.worldInput.clearHeld()
            val _ = callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W))
            assertEquals(
                "BubbleChatActivity must not forward 3D movement keys to host.worldInput",
                0f,
                warmHost.worldInput.axes.value.moveForward,
                0.0001f,
            )
        } finally {
            warmHost.softKeyHost.pop(entryId)
            warmHost.worldInput.clearHeld()
            warmHost.worldInput.worldActive = false
            warmHost.worldInput.viewportFocused = false
            val _ = controller.pause().stop().destroy()
        }
    }
}
