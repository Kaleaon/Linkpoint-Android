package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.viewer.BubbleChatActivity
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class PrivacyShieldComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quickPrefsDrawerTogglesPrivacyShieldWithoutMutatingSavedLabelPreferences() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setShowHoverText(true)
        host.setShowAvatarNameplates(true)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        val overrideSummary = app.getString(R.string.world_quick_prefs_labels_hidden_by_privacy_shield)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("quick_prefs_accordion_labels").performScrollTo().performClick()
        composeRule.waitForIdle()

        val shieldSwitch = composeRule.onNodeWithTag("quick_prefs_privacy_shield")
        val hoverTextSwitch = composeRule.onNodeWithTag("quick_prefs_hover_text")
        val nameplatesSwitch = composeRule.onNodeWithTag("quick_prefs_avatar_nameplates")

        val _ = hoverTextSwitch.performScrollTo()
        val _ = hoverTextSwitch.assertIsOn()
        val _ = hoverTextSwitch.assertIsEnabled()
        val _ = nameplatesSwitch.performScrollTo()
        val _ = nameplatesSwitch.assertIsOn()
        val _ = nameplatesSwitch.assertIsEnabled()

        val _ = shieldSwitch.performScrollTo()
        val _ = shieldSwitch.assertIsOff()
        val _ = shieldSwitch.performClick()
        composeRule.waitForIdle()

        val _ = shieldSwitch.assertIsOn()
        assertTrue(host.privacyShieldState.value.isActive)
        assertTrue(host.showHoverText.value)
        assertTrue(host.showAvatarNameplates.value)

        // Label switches indicate active Privacy Shield suppression while saved preferences stay true.
        val _ = hoverTextSwitch.performScrollTo()
        val _ = hoverTextSwitch.assertIsOff()
        val _ = hoverTextSwitch.assertIsNotEnabled()
        val _ = nameplatesSwitch.performScrollTo()
        val _ = nameplatesSwitch.assertIsOff()
        val _ = nameplatesSwitch.assertIsNotEnabled()
        assertEquals(2, composeRule.onAllNodesWithText(overrideSummary).fetchSemanticsNodes().size)
        assertTrue(host.showHoverText.value)
        assertTrue(host.showAvatarNameplates.value)

        val _ = shieldSwitch.performScrollTo()
        val _ = shieldSwitch.performClick()
        composeRule.waitForIdle()
        val _ = shieldSwitch.assertIsOff()
        assertFalse(host.privacyShieldState.value.isActive)
        assertTrue(host.showHoverText.value)
        assertTrue(host.showAvatarNameplates.value)

        // Turning Privacy Shield off restores both label switches to on and enabled.
        val _ = hoverTextSwitch.performScrollTo()
        val _ = hoverTextSwitch.assertIsOn()
        val _ = hoverTextSwitch.assertIsEnabled()
        val _ = nameplatesSwitch.performScrollTo()
        val _ = nameplatesSwitch.assertIsOn()
        val _ = nameplatesSwitch.assertIsEnabled()

        // Built-in Privacy Shield routine card is surfaced in QuickRoutinesSection.
        val routineCard = composeRule.onNodeWithTag("quick_routine_card_privacy_shield")
        val _ = routineCard.assertExists()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun topBarPrivacyShieldPillTurnsOffManualShieldAndHidesOnWideLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.onScreenRecordingStateChanged(false)
        host.setPrivacyShieldManualEnabled(true)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.DEFAULT) {
                    val snack = remember { SnackbarHostState() }
                    Scaffold(snackbarHost = { SnackbarHost(snack) }) { _ ->
                        Row {
                            HeaderActionIcons(
                                balance = "L$ ••••",
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                host = host,
                                snack = snack,
                            )
                        }
                    }
                }
            }

            val pill = composeRule.onNodeWithTag("topbar_privacy_shield_pill")
            val _ = pill.assertIsDisplayed()
            val _ = pill.assertWidthIsAtLeast(48.dp)
            val _ = pill.assertHeightIsAtLeast(48.dp)
            val _ = pill.assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.privacy_shield_topbar_state_active),
                ),
            )

            val _ = pill.performClick()
            composeRule.waitForIdle()

            assertFalse(host.privacyShieldState.value.isActive)
            assertFalse(host.privacyShieldState.value.manualEnabled)
            composeRule.onNodeWithTag("topbar_privacy_shield_pill").assertDoesNotExist()
        } finally {
            host.setPrivacyShieldManualEnabled(false)
            host.onScreenRecordingStateChanged(false)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun topBarPrivacyShieldPillRemainsVisibleOnNarrowLayoutAndShowsRecordingSnackbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val recordingToken = Any()
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(recordingToken, true)
        val expectedSnackbar = app.getString(R.string.privacy_shield_topbar_recording_locked_snackbar)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.DEFAULT) {
                    val snack = remember { SnackbarHostState() }
                    Scaffold(snackbarHost = { SnackbarHost(snack) }) { _ ->
                        Row {
                            HeaderActionIcons(
                                balance = "L$ ••••",
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                host = host,
                                snack = snack,
                            )
                        }
                    }
                }
            }

            // Narrow width (< 420dp) keeps the consolidated Account Hub slot and the
            // Privacy Shield pill visible in the top bar; no overflow trigger remains.
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
            composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()
            val pill = composeRule.onNodeWithTag("topbar_privacy_shield_pill")
            val _ = pill.assertIsDisplayed()
            val _ = pill.assertWidthIsAtLeast(48.dp)
            val _ = pill.assertHeightIsAtLeast(48.dp)
            val _ = pill.assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    app.getString(R.string.privacy_shield_topbar_state_recording),
                ),
            )

            val _ = pill.performClick()
            composeRule.waitForIdle()

            assertTrue(host.privacyShieldState.value.isActive)
            assertTrue(host.privacyShieldState.value.screenRecordingActive)
            assertFalse(host.privacyShieldState.value.manualEnabled)
            val _ = composeRule.onNodeWithText(expectedSnackbar).assertIsDisplayed()
        } finally {
            host.onScreenRecordingStateChanged(recordingToken, false)
            host.setPrivacyShieldManualEnabled(false)
        }
    }

    @Test
    fun topOverlayStackStacksAlertToastAndScreenshotBannerWithoutOverlap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        // The host is shared across tests in this JVM: a leaked Do Not Disturb flag would
        // silently drop the toast, and leftover toasts/coalesce state could suppress or
        // evict it, so start from a clean presentation state and restore DND afterwards.
        val wasDoNotDisturb = host.session.doNotDisturb.value
        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.onScreenCaptured()
        host.notificationPresentation.reset()

        val toastId = "privacy-stack-toast"
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                    Box(Modifier.fillMaxSize()) {
                        TopOverlayStack(
                            host = host,
                            privacyShield = privacyShield,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Enqueue only once composition is up: the toast auto-dismisses 6 seconds after
            // enqueue (NotificationPresentationCoordinator.TOAST_AUTO_DISMISS_MS) on a
            // background dispatcher, so enqueueing before setContent lets a slow first
            // composition under CI load expire it before the assertions below run.
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = toastId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.FRIEND_PRESENCE,
                    title = "Alice Resident is online",
                    subtitle = "Friend",
                    body = "Alice Resident signed in",
                    timestampMs = 1_700_000_000_000L,
                    modal = false,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("alert_toast_host").fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithTag("privacy_shield_screenshot_banner")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val toastNode = composeRule.onNodeWithTag("alert_toast_host")
            val bannerNode = composeRule.onNodeWithTag("privacy_shield_screenshot_banner")
            val _ = toastNode.assertIsDisplayed()
            val _ = bannerNode.assertIsDisplayed()

            val toastBounds = toastNode.getUnclippedBoundsInRoot()
            val bannerBounds = bannerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected alert toast ($toastBounds) and screenshot banner ($bannerBounds) not to overlap",
                toastBounds.bottom <= bannerBounds.top,
            )
        } finally {
            host.dismissAlertToast(toastId)
            host.dismissPrivacyShieldScreenshotNotice()
            host.session.setDoNotDisturb(wasDoNotDisturb)
        }
    }

    @Test
    fun screenshotBannerEnablesPrivacyShieldAndDismissesCleanly() {
        var enabledClicked = false
        var dismissedClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                PrivacyShieldScreenshotBanner(
                    onEnablePrivacyShield = { enabledClicked = true },
                    onDismiss = { dismissedClicked = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("privacy_shield_screenshot_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("privacy_shield_screenshot_banner_enable").performClick()
        val _ = composeRule.onNodeWithTag("privacy_shield_screenshot_banner_dismiss").performClick()
        composeRule.waitForIdle()

        assertTrue(enabledClicked)
        assertTrue(dismissedClicked)
    }

    @Test
    fun bubbleChatActivityLifecycleDoesNotClearOtherActiveRecordingTokens() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val otherWindowToken = Any()
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(otherWindowToken, true)
        try {
            val controller = Robolectric.buildActivity(BubbleChatActivity::class.java)
                .create()
                .start()
                .stop()
                .destroy()
            val _ = controller
            assertTrue(host.privacyShieldState.value.screenRecordingActive)
            assertTrue(host.privacyShieldState.value.isActive)
        } finally {
            host.onScreenRecordingStateChanged(otherWindowToken, false)
        }
        assertFalse(host.privacyShieldState.value.screenRecordingActive)
    }

    @Test
    fun alertToastHostReactivelyRedactsVisibleFriendPresenceToastAndBlocksProfileOnRlvaHideNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDoNotDisturb = host.session.doNotDisturb.value
        val previousProfileTarget = host.profileTarget.value
        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.notificationPresentation.reset()
        host.profileTarget.value = null

        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000042")
        val toastId = "rlva-reactive-presence-toast"
        var policy by mutableStateOf(NotificationPrivacyPolicy.UNRESTRICTED)
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalDisplayPrivacyPolicy provides policy) {
                    LinkpointTheme(palette = Palettes.byKey("ink")) {
                        AlertToastHost(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = toastId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.FRIEND_PRESENCE,
                    title = "Maya Lin",
                    body = "is now online",
                    timestampMs = 1_700_000_000_000L,
                    senderId = friendId.toString(),
                    senderName = "Maya Lin",
                    referenceId = NotificationRecord.FRIEND_PRESENCE_ONLINE,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText("Maya Lin").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            // Activating RLVa @shownames=n while the toast is visible immediately redacts title
            // without showing Privacy Shield copy, and tapping dismisses without opening profile.
            composeRule.runOnUiThread {
                policy = NotificationPrivacyPolicy(hideNames = true, hideLocation = false)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Maya Lin").assertDoesNotExist()
            val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.notif_fallback_resident)).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("is now online").assertIsDisplayed()
            composeRule.onNodeWithText(app.getString(R.string.privacy_shield_redacted_notification_body)).assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("alert_toast_card_$toastId").performClick()
            composeRule.waitForIdle()

            assertNull(host.profileTarget.value)
            assertTrue(host.activeAlertToasts.value.isEmpty())
        } finally {
            host.dismissAlertToast(toastId)
            host.profileTarget.value = previousProfileTarget
            host.session.setDoNotDisturb(wasDoNotDisturb)
        }
    }

    @Test
    fun friendPresenceCollectorRedactsToastAndLocalChatUnderRlvaShowNames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDoNotDisturb = host.session.doNotDisturb.value
        val wasRlvaEnabled = host.rlvaEnabled.value
        val wasToastEnabled = host.friendPresenceToast.value
        val wasLocalChatEnabled = host.friendPresenceLocalChat.value
        val previousFriends = host.session.friends.value
        val controllerId = UUID.randomUUID()
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000077")
        val fallbackResident = app.getString(UiComponentsR.string.notif_fallback_resident)
        val onlineBody = app.getString(R.string.friend_presence_online)
        val initialChatCount = host.session.chat.value.size

        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.setFriendPresenceToast(true)
        host.setFriendPresenceLocalChat(true)
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(controllerId, "Relay", "@shownames=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        host.notificationPresentation.reset()

        try {
            // Seed initial roster so collector initializes baseline, then transition friend online.
            setSessionFlow(
                host.session,
                "_friends",
                listOf(Friend(id = friendId, name = "Aria Vance", rightsGiven = 0, rightsHas = 0, online = false)),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.session.friends.value.any { it.id == friendId && it.online == false }
            }
            setSessionFlow(
                host.session,
                "_friends",
                listOf(Friend(id = friendId, name = "Aria Vance", rightsGiven = 0, rightsHas = 0, online = true)),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.activeAlertToasts.value.any { it.kind == NotificationKind.FRIEND_PRESENCE } &&
                    host.session.chat.value.size > initialChatCount
            }

            val toast = host.activeAlertToasts.value.last { it.kind == NotificationKind.FRIEND_PRESENCE }
            assertEquals(fallbackResident, toast.title)
            assertEquals(onlineBody, toast.body)
            assertNull(toast.senderId)
            assertNull(toast.senderName)
            assertFalse(toast.title.contains("Aria"))

            val chatNotice = host.session.chat.value.last().text
            assertEquals("$fallbackResident $onlineBody", chatNotice)
            assertFalse(chatNotice.contains("Aria"))
        } finally {
            val _ = host.session.rlva.processCommand(controllerId, "Relay", "@clear")
            setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
            host.setRlvaEnabled(wasRlvaEnabled)
            setSessionFlow(host.session, "_friends", previousFriends)
            host.setFriendPresenceToast(wasToastEnabled)
            host.setFriendPresenceLocalChat(wasLocalChatEnabled)
            host.notificationPresentation.reset()
            host.session.setDoNotDisturb(wasDoNotDisturb)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val owner: Any = runCatching {
            session.javaClass.getDeclaredField(fieldName)
            session
        }.getOrElse {
            session.javaClass.declaredFields
                .filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session)
                    runCatching { delegate.javaClass.getDeclaredField(fieldName) }
                        .map { delegate }
                        .getOrNull()
                }
        }
        val field = owner.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(owner) as MutableStateFlow<T>).value = value
    }
}
