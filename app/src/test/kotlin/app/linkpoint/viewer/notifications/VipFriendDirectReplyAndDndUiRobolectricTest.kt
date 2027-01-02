package app.linkpoint.viewer.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.Friend
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.AccountNotificationGroupSpec
import app.linkpoint.viewer.AndroidBackgroundNotificationPoster
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationChannelConfig
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.UnreadConversationSnapshot
import app.linkpoint.viewer.UnreadLine
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.FriendDetailSheetContent
import app.linkpoint.viewer.ui.NotificationAlertsAndTonesPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class VipFriendDirectReplyAndDndUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = app.getSystemService(NotificationManager::class.java)
    }

    private fun createHost(prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    private fun setVipChannelBypassDnd(revision: Int, bypass: Boolean) {
        val channelId = BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(revision)
        val existing = notificationManager.getNotificationChannel(channelId)
        if (existing != null) {
            existing.setBypassDnd(bypass)
        } else {
            val created = NotificationChannel(
                channelId,
                BackgroundNotificationChannel.VIP_FRIEND_IM.displayName,
                BackgroundNotificationChannel.VIP_FRIEND_IM.importance,
            ).apply {
                setBypassDnd(bypass)
            }
            notificationManager.createNotificationChannel(created)
        }
    }

    @Test
    fun androidPosterPreservesActiveVipChannelAcrossAllDirectReplyPathsAndReportsLiveCanBypassDnd() {
        val vipId = UUID.randomUUID()
        val regularId = UUID.randomUUID()
        val vipRevision = 2
        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = { channel ->
                if (channel == BackgroundNotificationChannel.VIP_FRIEND_IM) {
                    BackgroundNotificationChannelConfig(revision = vipRevision)
                } else {
                    BackgroundNotificationChannelConfig(revision = 1)
                }
            },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )

        val expectedVipChannelId = BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(vipRevision)
        val expectedPrivateChannelId = BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(1)

        // Ensure channel registration and verify live canBypassDnd() reflects OS channel state.
        poster.ensureChannelsRegistered()
        setVipChannelBypassDnd(vipRevision, bypass = false)
        assertFalse(poster.canChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM))
        setVipChannelBypassDnd(vipRevision, bypass = true)
        assertTrue(poster.canChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM))

        val vipRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = vipId, sessionId = null, peerName = "Partner VIP"),
            replyText = "On my way!",
            notificationId = 7101,
            channelId = BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1),
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val vipSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(vipId),
            notificationId = 7102,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            deliveryChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            title = "Partner VIP",
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = vipId,
                displayName = "Partner VIP",
            ),
            totalUnreadCount = 0,
            inboxLines = listOf("Hey!", "You: Queued"),
            latestLine = "You: Queued",
            latestTimestampMs = 2_000L,
            messages = listOf(
                UnreadLine(text = "Hey!", timestampMs = 1_000L, senderName = "Partner VIP", outgoing = false),
                UnreadLine(text = "Queued", timestampMs = 2_000L, senderName = "You", outgoing = true, queued = true),
            ),
            replyPeerId = vipId,
        )

        poster.postDirectReplySent(vipRequest, senderName = "You", timestampMs = 2_000L)
        assertEquals(expectedVipChannelId, shadowOf(notificationManager).getNotification(7101)?.channelId)

        poster.postDirectReplyQueued(
            request = vipRequest.copy(notificationId = 7102, channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId),
            senderName = "You",
            timestampMs = 2_000L,
            snapshot = vipSnapshot,
        )
        assertEquals(expectedVipChannelId, shadowOf(notificationManager).getNotification(7102)?.channelId)

        poster.postDirectReplyDisconnected(vipRequest.copy(notificationId = 7103))
        assertEquals(expectedVipChannelId, shadowOf(notificationManager).getNotification(7103)?.channelId)

        poster.postDirectReplyStaleSession(vipRequest.copy(notificationId = 7104))
        assertEquals(expectedVipChannelId, shadowOf(notificationManager).getNotification(7104)?.channelId)

        poster.postDirectReplyBlocked(vipRequest.copy(notificationId = 7105))
        assertEquals(expectedVipChannelId, shadowOf(notificationManager).getNotification(7105)?.channelId)

        // Non-VIP private IM direct replies remain on PRIVATE_IM.
        val regularRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = regularId, sessionId = null, peerName = "Regular Friend"),
            replyText = "Hello",
            notificationId = 7106,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(1),
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        poster.postDirectReplySent(regularRequest, senderName = "You", timestampMs = 2_000L)
        assertEquals(expectedPrivateChannelId, shadowOf(notificationManager).getNotification(7106)?.channelId)
    }

    @Test
    fun androidPosterPreservesAccountScopedVipChannelAcrossAllDirectReplyPaths() {
        val prefs = Prefs(app)
        val scopeMain = prefs.canonicalAccountScope("agni", "Maya Linden")
        val vipId = UUID.randomUUID()
        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = { BackgroundNotificationChannelConfig(revision = 1) },
            isChatBubblesEnabled = { false },
            sdkIntProvider = { Build.VERSION_CODES.VANILLA_ICE_CREAM },
        )
        poster.ensureChannelsRegistered()
        poster.syncAccountNotificationGroups(
            listOf(
                AccountNotificationGroupSpec(
                    accountScope = scopeMain,
                    displayName = "Maya Linden (Main)",
                    toneUri = null,
                    useDistinctGroup = true,
                    channelRevisions = mapOf(BackgroundNotificationChannel.VIP_FRIEND_IM to 2),
                ),
            ),
        )

        val expectedScopedVipId = BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedChannelId(scopeMain, revision = 2)
        val scopedVipRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = vipId, sessionId = null, peerName = "Partner VIP"),
            replyText = "Heading over!",
            notificationId = 7201,
            channelId = BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedChannelId(
                scopeMain,
                prefs.accountNotificationChannelRevision(scopeMain, BackgroundNotificationChannel.VIP_FRIEND_IM.channelId),
            ),
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
            accountScope = scopeMain,
        )
        val scopedVipSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(vipId),
            notificationId = 7202,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            deliveryChannel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            title = "Partner VIP",
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = vipId,
                displayName = "Partner VIP",
            ),
            totalUnreadCount = 0,
            inboxLines = listOf("Hey!", "You: Queued"),
            latestLine = "You: Queued",
            latestTimestampMs = 2_000L,
            messages = listOf(
                UnreadLine(text = "Hey!", timestampMs = 1_000L, senderName = "Partner VIP", outgoing = false),
                UnreadLine(text = "Queued", timestampMs = 2_000L, senderName = "You", outgoing = true, queued = true),
            ),
            replyPeerId = vipId,
            accountScope = scopeMain,
        )

        poster.postDirectReplySent(scopedVipRequest, senderName = "You", timestampMs = 2_000L)
        val sentNotif = shadowOf(notificationManager).getNotification(7201)
        assertEquals(expectedScopedVipId, sentNotif?.channelId)
        for (action in sentNotif!!.actions) {
            val savedIntent = shadowOf(action.actionIntent).savedIntent
            assertEquals(scopeMain, savedIntent.getStringExtra(ChatDirectReply.EXTRA_ACCOUNT_SCOPE))
            assertEquals(expectedScopedVipId, savedIntent.getStringExtra(ChatDirectReply.EXTRA_CHANNEL_ID))
        }

        poster.postDirectReplyQueued(
            request = scopedVipRequest.copy(notificationId = 7202),
            senderName = "You",
            timestampMs = 2_000L,
            snapshot = scopedVipSnapshot,
        )
        val queuedNotif = shadowOf(notificationManager).getNotification(7202)
        assertEquals(expectedScopedVipId, queuedNotif?.channelId)
        for (action in queuedNotif!!.actions) {
            val savedIntent = shadowOf(action.actionIntent).savedIntent
            assertEquals(scopeMain, savedIntent.getStringExtra(ChatDirectReply.EXTRA_ACCOUNT_SCOPE))
            assertEquals(expectedScopedVipId, savedIntent.getStringExtra(ChatDirectReply.EXTRA_CHANNEL_ID))
        }

        poster.postDirectReplyDisconnected(scopedVipRequest.copy(notificationId = 7203))
        assertEquals(expectedScopedVipId, shadowOf(notificationManager).getNotification(7203)?.channelId)

        poster.postDirectReplyStaleSession(scopedVipRequest.copy(notificationId = 7204))
        assertEquals(expectedScopedVipId, shadowOf(notificationManager).getNotification(7204)?.channelId)

        poster.postDirectReplyBlocked(scopedVipRequest.copy(notificationId = 7205))
        assertEquals(expectedScopedVipId, shadowOf(notificationManager).getNotification(7205)?.channelId)
    }

    @Test
    fun notificationAlertsPanelSurfacesOsDndStatusRefreshesOnResumeAndLaunchesChannelSettings() {
        val host = createHost("vip_dnd_panel_ui_test")
        host.backgroundNotifications.ensureChannelsRegistered()
        setVipChannelBypassDnd(revision = 1, bypass = false)

        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(host = host)
                    }
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("sound_notif_vip_dnd_status")
                .fetchSemanticsNodes().isNotEmpty()
        }
        val statusNode = composeRule.onNodeWithTag("sound_notif_vip_dnd_status")
        val openSettingsButton = composeRule.onNodeWithTag("sound_notif_vip_dnd_settings_button")
        val _ = statusNode.performScrollTo()
        val _ = statusNode.assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = statusNode.assertTextContains("Off", substring = true)
                true
            }.getOrDefault(false)
        }
        val _ = openSettingsButton.performScrollTo()
        val _ = openSettingsButton.assertIsDisplayed()
        assertTrue(openSettingsButton.getUnclippedBoundsInRoot().height >= 48.dp)

        // Duplicate VipDndOverrideStatusBanner must not render alongside VipDndOverrideStatusSection.
        composeRule.onNodeWithTag("sound_notif_vip_friend_im_dnd_required").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_notif_vip_friend_im_dnd_open_settings").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_notif_vip_friend_im_dnd_active").assertDoesNotExist()

        // Tapping the one-tap button launches Android channel settings for vip_friend_im_v1.
        val _ = openSettingsButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            shadowOf(app).peekNextStartedActivity() != null
        }
        val intent = shadowOf(app).nextStartedActivity
        assertNotNull(intent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, intent.action)
        assertEquals(
            BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1),
            intent.getStringExtra(Settings.EXTRA_CHANNEL_ID),
        )

        // Simulate user enabling Override Do Not Disturb in Android settings and returning (ON_RESUME).
        composeRule.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            setVipChannelBypassDnd(revision = 1, bypass = true)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = statusNode.assertTextContains("Enabled", substring = true)
                true
            }.getOrDefault(false)
        }
        val _ = statusNode.assertIsDisplayed()
        openSettingsButton.assertDoesNotExist()
        composeRule.onNodeWithTag("sound_notif_vip_friend_im_dnd_required").assertDoesNotExist()
        composeRule.onNodeWithTag("sound_notif_vip_friend_im_dnd_active").assertDoesNotExist()
    }

    @Test
    fun friendDetailSheetSurfacesOsDndStatusForStarredVipAndRefreshesOnResume() {
        val host = createHost("vip_dnd_friend_sheet_ui_test")
        host.backgroundNotifications.ensureChannelsRegistered()
        setVipChannelBypassDnd(revision = 1, bypass = false)

        val friendId = UUID.randomUUID()
        val friend = Friend(id = friendId, name = "Partner VIP", online = true, rightsGiven = 0, rightsHas = 0)
        host.toggleVipFriend(friendId)

        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    FriendDetailSheetContent(
                        host = host,
                        friend = friend,
                        isConnected = true,
                        contacts = emptyList(),
                        contactSetState = ContactSetState(),
                        mutedIds = emptySet(),
                        onClose = {},
                        onOpenProfile = { _, _ -> },
                        onRequestRemoveFriend = {},
                        onOpenSetsManager = {},
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("friend_vip_dnd_required")
                .fetchSemanticsNodes().isNotEmpty()
        }
        val openSettingsButton = composeRule.onNodeWithTag("friend_vip_dnd_open_settings")
        val _ = openSettingsButton.performScrollTo()
        val _ = openSettingsButton.assertIsDisplayed()
        assertTrue(openSettingsButton.getUnclippedBoundsInRoot().height >= 48.dp)

        val _ = openSettingsButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            shadowOf(app).peekNextStartedActivity() != null
        }
        val intent = shadowOf(app).nextStartedActivity
        assertNotNull(intent)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, intent.action)
        assertEquals(
            BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(1),
            intent.getStringExtra(Settings.EXTRA_CHANNEL_ID),
        )

        // Enabling OS bypass and resuming refreshes the banner to active state.
        composeRule.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            setVipChannelBypassDnd(revision = 1, bypass = true)
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("friend_vip_dnd_active")
                .fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("friend_vip_dnd_active").assertIsDisplayed()
    }
}
