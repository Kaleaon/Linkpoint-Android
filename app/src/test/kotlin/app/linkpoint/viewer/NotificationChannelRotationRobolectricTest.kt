package app.linkpoint.viewer

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.RemoteInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notifyAppUpdates
import app.linkpoint.viewer.data.notifyMissedVoiceCalls
import app.linkpoint.viewer.data.notifyRadarImportanceMigrated
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.notifications.ChatDirectReply
import app.linkpoint.viewer.notifications.ChatDirectReplyReceiver
import app.linkpoint.viewer.notifications.DirectReplyRequest
import app.linkpoint.viewer.notifications.DirectReplyTarget
import app.linkpoint.viewer.tiles.cancelNonForegroundActiveNotifications
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.viewer.host.R as ViewerHostR

@RunWith(RobolectricTestRunner::class)
class NotificationChannelRotationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun rotateChannelPreservesOsCustomizationsAcrossRevisionsAndDeletesOldChannel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
        )

        // Create a fresh v10 channel with customized user OS settings
        val customPattern = longArrayOf(0L, 150L, 100L, 300L)
        val v10 = NotificationChannel(
            BackgroundNotificationChannel.PRIVATE_IM.versionedChannelId(10),
            "Private IMs",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            enableVibration(true)
            vibrationPattern = customPattern
            lightColor = Color.MAGENTA
            enableLights(true)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
            setShowBadge(false)
            setAllowBubbles(false)
        }
        nm.createNotificationChannel(v10)
        assertArrayEquals(customPattern, nm.getNotificationChannel("private_im_v10")?.vibrationPattern)

        poster.rotateChannel(
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            previousRevision = 10,
            newRevision = 11,
            toneUri = "content://media/internal/audio/media/999",
        )

        assertNull("Prior v10 channel should be deleted after rotation", nm.getNotificationChannel("private_im_v10"))
        val v11 = nm.getNotificationChannel("private_im_v11")
        assertNotNull("New v11 channel must exist", v11)
        assertEquals(NotificationManager.IMPORTANCE_LOW, v11!!.importance)
        assertArrayEquals(customPattern, v11.vibrationPattern)
        assertTrue("Enabled vibration flag must be preserved", v11.shouldVibrate())
        assertEquals(Color.MAGENTA, v11.lightColor)
        assertTrue(v11.shouldShowLights())
        assertEquals(Notification.VISIBILITY_SECRET, v11.lockscreenVisibility)
        assertFalse(v11.canShowBadge())
        assertFalse(v11.canBubble())

        // Also verify disabled vibration is preserved when shouldVibrate() == false
        // and unplayable/null tone URIs fall back to the system default notification sound
        v11.enableVibration(false)
        nm.createNotificationChannel(v11)
        poster.rotateChannel(
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            previousRevision = 11,
            newRevision = 12,
            toneUri = "content://nonexistent.provider/missing_tone",
        )
        assertNull(nm.getNotificationChannel("private_im_v11"))
        val v12 = nm.getNotificationChannel("private_im_v12")
        assertNotNull(v12)
        assertFalse("Disabled vibration flag must remain false after rotation", v12!!.shouldVibrate())
        assertEquals(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
            v12.sound,
        )
    }

    @Test
    fun setNotificationToneNoOpsForUnchangedCustomOrSystemDefaultUri() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nm = app.getSystemService(NotificationManager::class.java)!!
        host.backgroundNotifications.ensureChannelsRegistered()

        val initialRevision = host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM] ?: 1
        assertEquals(1, initialRevision)
        assertNotNull(nm.getNotificationChannel("private_im_v1"))

        val systemDefaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.toString()

        // Confirming system default or null/blank while already on default must not rotate
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, "   ")
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, systemDefaultUri)
        runBlocking { host.awaitPendingToneRotations() }

        assertEquals(1, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertEquals(1, host.prefs.notificationChannelRevision(BackgroundNotificationChannel.PRIVATE_IM.channelId))
        assertNotNull(nm.getNotificationChannel("private_im_v1"))
        assertNull(nm.getNotificationChannel("private_im_v2"))

        // Selecting a custom tone rotates v1 -> v2
        val customTone = "content://media/internal/audio/media/55"
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, customTone)
        assertEquals(customTone, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertEquals(customTone, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertNull(nm.getNotificationChannel("private_im_v1"))
        assertNotNull(nm.getNotificationChannel("private_im_v2"))

        // Confirming the exact same custom tone must not rotate again
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, "  $customTone  ")
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertNotNull(nm.getNotificationChannel("private_im_v2"))
        assertNull(nm.getNotificationChannel("private_im_v3"))

        // Switching back to system default rotates v2 -> v3 and stores null
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, systemDefaultUri)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(3, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertNull(host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertNull(nm.getNotificationChannel("private_im_v2"))
        assertNotNull(nm.getNotificationChannel("private_im_v3"))
    }

    @Test
    fun directReplySentAndDisconnectedPostToLiveActiveChannelAndNeverRecreateV1() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)
        // Simulate channels having already been rotated away from v1
        nm.deleteNotificationChannel("private_im_v1")
        nm.deleteNotificationChannel("group_chat_v1")

        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = { channel ->
                when (channel) {
                    BackgroundNotificationChannel.PRIVATE_IM -> BackgroundNotificationChannelConfig(revision = 2)
                    BackgroundNotificationChannel.GROUP_CHAT -> BackgroundNotificationChannelConfig(revision = 2)
                    else -> BackgroundNotificationChannelConfig(revision = 1)
                }
            },
        )

        val peerId = UUID.randomUUID()
        val staleImRequest = DirectReplyRequest(
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Alice"),
            replyText = "On my way!",
            notificationId = 2150,
            channelId = "private_im_v1",
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        poster.postDirectReplySent(staleImRequest, senderName = "You", timestampMs = 10_000L)

        val imNotif = shadowNm.getNotification(2150)
        assertNotNull(imNotif)
        assertEquals("private_im_v2", imNotif.channelId)
        assertNull("Stale private_im_v1 must never be recreated", nm.getNotificationChannel("private_im_v1"))
        assertNotNull(nm.getNotificationChannel("private_im_v2"))

        val groupId = UUID.randomUUID()
        val staleGroupRequest = DirectReplyRequest(
            target = DirectReplyTarget.GroupChat(groupId = groupId, groupName = "Builders"),
            replyText = "Hello group!",
            notificationId = 2151,
            channelId = "group_chat_v1",
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        poster.postDirectReplyDisconnected(staleGroupRequest)

        val groupNotif = shadowNm.getNotification(2151)
        assertNotNull(groupNotif)
        assertEquals("group_chat_v2", groupNotif.channelId)
        assertNull("Stale group_chat_v1 must never be recreated", nm.getNotificationChannel("group_chat_v1"))
        assertNotNull(nm.getNotificationChannel("group_chat_v2"))
    }

    @Test
    fun settingsBackupImportResetAndUndoSyncNotificationTonesAndRotateOnlyChangedChannels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nm = app.getSystemService(NotificationManager::class.java)!!
        host.backgroundNotifications.ensureChannelsRegistered()

        // Customize OS importance on PRIVATE_IM v1 and set a custom tone -> v2
        val v1 = nm.getNotificationChannel("private_im_v1")!!
        v1.importance = NotificationManager.IMPORTANCE_LOW
        nm.createNotificationChannel(v1)

        val customTone = "content://media/internal/audio/media/88"
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, customTone)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertEquals(1, host.notificationChannelRevisions.value[BackgroundNotificationChannel.GROUP_CHAT])

        // Export SOCIAL_AO backup
        val exportedJson = host.exportSettingsBackupJson(setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(exportedJson.contains("notify_tone_private_im"))
        assertFalse(exportedJson.contains("notify_channel_rev_"))

        // Reset SOCIAL_AO -> only PRIVATE_IM changed (custom -> null), GROUP_CHAT stays rev 1
        val rollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
        assertNull(host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(3, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertEquals(1, host.notificationChannelRevisions.value[BackgroundNotificationChannel.GROUP_CHAT])
        val v3 = nm.getNotificationChannel("private_im_v3")
        assertNotNull(v3)
        assertEquals(NotificationManager.IMPORTANCE_LOW, v3!!.importance)

        // Undo reset -> PRIVATE_IM restored (null -> customTone), rotates v3 -> v4; GROUP_CHAT still rev 1
        host.restoreSettingsRollback(rollback)
        assertEquals(customTone, host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(4, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertEquals(1, host.notificationChannelRevisions.value[BackgroundNotificationChannel.GROUP_CHAT])
        val v4 = nm.getNotificationChannel("private_im_v4")
        assertNotNull(v4)
        assertEquals(NotificationManager.IMPORTANCE_LOW, v4!!.importance)

        // Re-importing the exact same backup performs zero additional rotations
        val decoded = (SettingsBackupCodec.decode(exportedJson) as SettingsBackupParseResult.Success).document
        val _ = host.importSettingsBackup(decoded, setOf(SettingsCategory.SOCIAL_AO))
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(4, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertEquals(1, host.notificationChannelRevisions.value[BackgroundNotificationChannel.GROUP_CHAT])
    }

    @Test
    fun setNotificationToneRotatesChannelWhenOsChannelSoundWasOverridden() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nm = app.getSystemService(NotificationManager::class.java)!!
        host.backgroundNotifications.ensureChannelsRegistered()

        val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        assertEquals(1, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        val v1 = nm.getNotificationChannel("private_im_v1")
        assertNotNull(v1)
        assertEquals(defaultUri, v1!!.sound)

        // Simulate user overriding the OS channel sound to Silent in Android Settings while
        // app prefs still record system default (null).
        v1.setSound(null, null)
        nm.createNotificationChannel(v1)
        assertNull(nm.getNotificationChannel("private_im_v1")?.sound)

        // Re-selecting system default must detect the OS override and rotate v1 -> v2.
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertNull(nm.getNotificationChannel("private_im_v1"))
        val v2 = nm.getNotificationChannel("private_im_v2")
        assertNotNull(v2)
        assertEquals(defaultUri, v2!!.sound)

        // Switch to Silent -> rotates v2 -> v3 with null OS channel sound.
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(3, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        val v3 = nm.getNotificationChannel("private_im_v3")
        assertNotNull(v3)
        assertNull(v3!!.sound)

        // Simulate user overriding the Silent OS channel back to an audible sound in Android Settings.
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        v3.setSound(defaultUri, attrs)
        nm.createNotificationChannel(v3)
        assertEquals(defaultUri, nm.getNotificationChannel("private_im_v3")?.sound)

        // Re-selecting Silent must detect the OS override and rotate v3 -> v4 with null sound.
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, Prefs.NOTIFICATION_TONE_SILENT)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(4, host.notificationChannelRevisions.value[BackgroundNotificationChannel.PRIVATE_IM])
        assertNull(nm.getNotificationChannel("private_im_v3"))
        val v4 = nm.getNotificationChannel("private_im_v4")
        assertNotNull(v4)
        assertNull(v4!!.sound)
    }

    @Test
    fun keywordAlertsChannelEnablesBubblesPreservesRotationAndPostsInlineReplyAndBubblesForImAndGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)
        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
        )

        poster.ensureChannelsRegistered()

        val keywordV1 = nm.getNotificationChannel("keyword_alerts_v1")
        assertNotNull("keyword_alerts_v1 must be registered", keywordV1)
        assertTrue("Fresh keyword_alerts_v1 channel must allow bubbles", keywordV1!!.canBubble())

        // Rotating KEYWORD_ALERTS preserves user's disabled bubble preference.
        keywordV1.setAllowBubbles(false)
        nm.createNotificationChannel(keywordV1)
        poster.rotateChannel(
            channel = BackgroundNotificationChannel.KEYWORD_ALERTS,
            previousRevision = 1,
            newRevision = 2,
            toneUri = null,
        )
        val keywordV2 = nm.getNotificationChannel("keyword_alerts_v2")
        assertNotNull(keywordV2)
        assertFalse("Rotating KEYWORD_ALERTS must preserve priorChannel.canBubble()", keywordV2!!.canBubble())

        // Post keyword-escalated private IM, group chat, and local chat notifications.
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = BackgroundNotificationManager.privateImKey(peerId),
                notificationId = 2201,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                deliveryChannel = BackgroundNotificationChannel.KEYWORD_ALERTS,
                title = "Alice",
                deepLink = NotificationDeepLink(NotificationDestination.PRIVATE_IM, peerId, "Alice"),
                totalUnreadCount = 1,
                inboxLines = listOf("Urgent ping!"),
                latestLine = "Urgent ping!",
                latestTimestampMs = 1_000L,
                replyPeerId = peerId,
                replySessionId = peerId,
            ),
        )
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = BackgroundNotificationManager.groupChatKey(groupId),
                notificationId = 2202,
                baseChannel = BackgroundNotificationChannel.GROUP_CHAT,
                deliveryChannel = BackgroundNotificationChannel.KEYWORD_ALERTS,
                title = "Builders",
                deepLink = NotificationDeepLink(NotificationDestination.GROUP_CHAT, groupId, "Builders"),
                totalUnreadCount = 1,
                inboxLines = listOf("Alice: Auction now!"),
                latestLine = "Alice: Auction now!",
                latestTimestampMs = 2_000L,
            ),
        )
        poster.postConversation(
            UnreadConversationSnapshot(
                conversationKey = NotificationIdAllocator.KEY_LOCAL_CHAT,
                notificationId = NotificationIdAllocator.LOCAL_CHAT_NOTIFICATION_ID,
                baseChannel = BackgroundNotificationChannel.LOCAL_CHAT,
                deliveryChannel = BackgroundNotificationChannel.KEYWORD_ALERTS,
                title = "Local Chat",
                deepLink = NotificationDeepLink(NotificationDestination.LOCAL_CHAT, peerId, "Local Chat"),
                totalUnreadCount = 1,
                inboxLines = listOf("Alice: Auction in local!"),
                latestLine = "Alice: Auction in local!",
                latestTimestampMs = 3_000L,
            ),
        )

        val imNotif = shadowNm.getNotification(2201)
        assertNotNull(imNotif)
        assertEquals("conv_im_$peerId", imNotif.shortcutId)
        assertNotNull("Escalated private IM must attach BubbleMetadata", imNotif.bubbleMetadata)
        assertTrue(
            "Escalated private IM must attach inline RemoteInput reply action",
            imNotif.actions?.any { action -> action.remoteInputs?.any { it.resultKey == ChatDirectReply.KEY_TEXT_REPLY } == true } == true,
        )

        val groupNotif = shadowNm.getNotification(2202)
        assertNotNull(groupNotif)
        assertEquals("conv_group_$groupId", groupNotif.shortcutId)
        assertNotNull("Escalated group chat must attach BubbleMetadata", groupNotif.bubbleMetadata)
        assertTrue(
            "Escalated group chat must attach inline RemoteInput reply action",
            groupNotif.actions?.any { action -> action.remoteInputs?.any { it.resultKey == ChatDirectReply.KEY_TEXT_REPLY } == true } == true,
        )

        val localNotif = shadowNm.getNotification(NotificationIdAllocator.LOCAL_CHAT_NOTIFICATION_ID)
        assertNotNull(localNotif)
        assertNull("Local chat keyword alert must not attach a conversation shortcut", localNotif.shortcutId)
        assertNull("Local chat keyword alert must not attach BubbleMetadata", localNotif.bubbleMetadata)
        assertTrue(
            "Local chat keyword alert must not attach inline reply action",
            localNotif.actions.isNullOrEmpty(),
        )
    }

    @Test
    fun incomingVoiceCallRingtoneRotatesVersionedChannelsPreservesRingtoneUsageAndTargetsActiveRevision() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nm = app.getSystemService(NotificationManager::class.java)!!

        // Initial default revision is 2 (voice_incoming_call_v2) with default ringtone URI.
        assertEquals(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION, host.incomingVoiceCallChannelRevision.value)
        assertEquals(2, host.prefs.incomingVoiceCallChannelRevision)
        VoiceCallNotifications.ensureChannels(
            context = app,
            nm = nm,
            incomingRevision = host.incomingVoiceCallChannelRevision.value,
            incomingToneUri = host.incomingVoiceCallRingtoneUri.value,
        )
        val v2 = nm.getNotificationChannel("voice_incoming_call_v2")
        assertNotNull(v2)
        assertEquals(AudioAttributes.USAGE_NOTIFICATION_RINGTONE, v2!!.audioAttributes?.usage)
        assertEquals(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), v2.sound)

        // Setting a custom ringtone rotates v2 -> v3 and deletes v2.
        val customRingtone = "content://media/internal/audio/media/321"
        host.setIncomingVoiceCallRingtone(customRingtone)
        assertEquals(customRingtone, host.incomingVoiceCallRingtoneUri.value)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(3, host.incomingVoiceCallChannelRevision.value)
        assertEquals(customRingtone, host.incomingVoiceCallRingtoneUri.value)
        assertNull(nm.getNotificationChannel("voice_incoming_call_v2"))
        val v3 = nm.getNotificationChannel("voice_incoming_call_v3")
        assertNotNull(v3)
        assertEquals(AudioAttributes.USAGE_NOTIFICATION_RINGTONE, v3!!.audioAttributes?.usage)

        // Channel settings intent targets the active revision (v3).
        val settingsIntent = VoiceCallNotifications.buildIncomingChannelSettingsIntent(
            packageName = app.packageName,
            revision = host.incomingVoiceCallChannelRevision.value,
        )
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("voice_incoming_call_v3", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        // Setting Silent rotates v3 -> v4 with null sound.
        host.setIncomingVoiceCallRingtone(Prefs.NOTIFICATION_TONE_SILENT)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(4, host.incomingVoiceCallChannelRevision.value)
        assertEquals(Prefs.NOTIFICATION_TONE_SILENT, host.incomingVoiceCallRingtoneUri.value)
        assertNull(nm.getNotificationChannel("voice_incoming_call_v3"))
        val v4 = nm.getNotificationChannel("voice_incoming_call_v4")
        assertNotNull(v4)
        assertNull(v4!!.sound)

        // Backup exports notify_tone_voice_incoming_call under SOCIAL_AO and excludes notify_channel_rev_*.
        val exportedJson = host.exportSettingsBackupJson(setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(exportedJson.contains("notify_tone_voice_incoming_call"))
        assertFalse(exportedJson.contains("notify_channel_rev_"))

        // Reset restores default ringtone (null) and rotates v4 -> v5; undo restores Silent and rotates v5 -> v6.
        val rollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
        assertNull(host.incomingVoiceCallRingtoneUri.value)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(5, host.incomingVoiceCallChannelRevision.value)
        val v5 = nm.getNotificationChannel("voice_incoming_call_v5")
        assertNotNull(v5)
        assertEquals(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), v5!!.sound)

        host.restoreSettingsRollback(rollback)
        assertEquals(Prefs.NOTIFICATION_TONE_SILENT, host.incomingVoiceCallRingtoneUri.value)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(6, host.incomingVoiceCallChannelRevision.value)
        val v6 = nm.getNotificationChannel("voice_incoming_call_v6")
        assertNotNull(v6)
        assertNull(v6!!.sound)
    }

    @Test
    fun appUpdatesChannelRotatesVersionedChannelsPreservesOsCustomizationsAndSyncsBackup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nm = app.getSystemService(NotificationManager::class.java)!!

        // Seed legacy unversioned app_updates channel to confirm cleanup on ensureChannel.
        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.CHANNEL_ID,
                "App Updates",
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        assertNotNull(nm.getNotificationChannel("app_updates"))

        assertEquals(UpdateNotifications.DEFAULT_CHANNEL_REVISION, host.appUpdatesChannelRevision.value)
        UpdateNotifications.ensureChannel(
            context = app,
            revision = host.appUpdatesChannelRevision.value,
            toneUri = host.appUpdatesToneUri.value,
        )
        assertNull("Legacy app_updates channel should be retired", nm.getNotificationChannel("app_updates"))
        val v1 = nm.getNotificationChannel("app_updates_v1")
        assertNotNull(v1)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, v1!!.importance)
        assertEquals(AudioAttributes.USAGE_NOTIFICATION, v1.audioAttributes?.usage)
        assertEquals(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), v1.sound)

        // Customize OS channel attributes before rotation.
        val customPattern = longArrayOf(0L, 140L, 90L, 280L)
        v1.importance = NotificationManager.IMPORTANCE_LOW
        v1.enableVibration(true)
        v1.vibrationPattern = customPattern
        v1.setShowBadge(false)
        nm.createNotificationChannel(v1)

        val customTone = "content://media/internal/audio/media/412"
        host.setAppUpdatesTone(customTone)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(2, host.appUpdatesChannelRevision.value)
        assertEquals(customTone, host.appUpdatesToneUri.value)
        assertNull(nm.getNotificationChannel("app_updates_v1"))
        val v2 = nm.getNotificationChannel("app_updates_v2")
        assertNotNull(v2)
        assertEquals(NotificationManager.IMPORTANCE_LOW, v2!!.importance)
        assertTrue(v2.shouldVibrate())
        assertArrayEquals(customPattern, v2.vibrationPattern)
        assertFalse(v2.canShowBadge())
        assertEquals(AudioAttributes.USAGE_NOTIFICATION, v2.audioAttributes?.usage)

        val settingsIntent = UpdateNotifications.buildChannelSettingsIntent(
            packageName = app.packageName,
            revision = host.appUpdatesChannelRevision.value,
        )
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("app_updates_v2", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        // Silent tone rotates v2 -> v3 with null sound.
        host.setAppUpdatesTone(Prefs.NOTIFICATION_TONE_SILENT)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(3, host.appUpdatesChannelRevision.value)
        assertEquals(Prefs.NOTIFICATION_TONE_SILENT, host.appUpdatesToneUri.value)
        assertNull(nm.getNotificationChannel("app_updates_v2"))
        val v3 = nm.getNotificationChannel("app_updates_v3")
        assertNotNull(v3)
        assertNull(v3!!.sound)

        // Toggle + tone export under SOCIAL_AO; reset and undo rotate cleanly.
        host.setNotifyAppUpdates(false)
        val exportedJson = host.exportSettingsBackupJson(setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(exportedJson.contains("notify_app_updates"))
        assertTrue(exportedJson.contains("notify_tone_app_updates"))
        assertFalse(exportedJson.contains("notify_channel_rev_"))

        val rollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(host.notifyAppUpdates.value)
        assertNull(host.appUpdatesToneUri.value)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(4, host.appUpdatesChannelRevision.value)
        assertEquals(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
            nm.getNotificationChannel("app_updates_v4")?.sound,
        )

        host.restoreSettingsRollback(rollback)
        assertFalse(host.notifyAppUpdates.value)
        assertEquals(Prefs.NOTIFICATION_TONE_SILENT, host.appUpdatesToneUri.value)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(5, host.appUpdatesChannelRevision.value)
        assertNull(nm.getNotificationChannel("app_updates_v5")?.sound)
    }

    @Test
    fun appUpdatesEnsureChannelMigratesLegacyChannelOsCustomizationsBeforeDeletingLegacy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)!!
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        val customPattern = longArrayOf(0L, 110L, 75L, 220L)
        nm.createNotificationChannel(
            NotificationChannel(
                UpdateNotifications.CHANNEL_ID,
                "App Updates",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                enableVibration(true)
                vibrationPattern = customPattern
                lightColor = Color.CYAN
                enableLights(true)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
                setShowBadge(false)
            },
        )

        UpdateNotifications.ensureChannel(
            context = app,
            revision = UpdateNotifications.DEFAULT_CHANNEL_REVISION,
            toneUri = Prefs.NOTIFICATION_TONE_SILENT,
        )

        assertNull("Legacy app_updates channel should be deleted after migration", nm.getNotificationChannel(UpdateNotifications.CHANNEL_ID))
        val v1 = nm.getNotificationChannel(UpdateNotifications.channelId(UpdateNotifications.DEFAULT_CHANNEL_REVISION))
        assertNotNull(v1)
        assertEquals(NotificationManager.IMPORTANCE_LOW, v1!!.importance)
        assertTrue(v1.shouldVibrate())
        assertArrayEquals(customPattern, v1.vibrationPattern)
        assertEquals(Color.CYAN, v1.lightColor)
        assertTrue(v1.shouldShowLights())
        assertEquals(Notification.VISIBILITY_SECRET, v1.lockscreenVisibility)
        assertFalse(v1.canShowBadge())
        assertNull(v1.sound)
    }

    @Test
    fun missedVoiceCallChannelRotatesVersionedChannelsPreservesOsCustomizationsAndPostsToActiveRevision() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Seed legacy unversioned voice_missed_call channel to confirm cleanup.
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.CHANNEL_MISSED_CALL,
                "Missed Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        assertNotNull(nm.getNotificationChannel("voice_missed_call"))

        assertEquals(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION, host.missedVoiceCallChannelRevision.value)
        VoiceCallNotifications.ensureChannels(
            context = app,
            nm = nm,
            missedRevision = host.missedVoiceCallChannelRevision.value,
            missedToneUri = host.missedVoiceCallToneUri.value,
        )
        assertNull("Legacy voice_missed_call channel should be retired", nm.getNotificationChannel("voice_missed_call"))
        val v1 = nm.getNotificationChannel("voice_missed_call_v1")
        assertNotNull(v1)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, v1!!.importance)
        assertEquals(AudioAttributes.USAGE_NOTIFICATION, v1.audioAttributes?.usage)
        assertEquals(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), v1.sound)

        // Customize OS attributes before rotation.
        v1.importance = NotificationManager.IMPORTANCE_LOW
        v1.enableLights(true)
        v1.lightColor = Color.CYAN
        nm.createNotificationChannel(v1)

        val customTone = "content://media/internal/audio/media/519"
        host.setMissedVoiceCallTone(customTone)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(2, host.missedVoiceCallChannelRevision.value)
        assertEquals(customTone, host.missedVoiceCallToneUri.value)
        assertNull(nm.getNotificationChannel("voice_missed_call_v1"))
        val v2 = nm.getNotificationChannel("voice_missed_call_v2")
        assertNotNull(v2)
        assertEquals(NotificationManager.IMPORTANCE_LOW, v2!!.importance)
        assertTrue(v2.shouldShowLights())
        assertEquals(Color.CYAN, v2.lightColor)
        assertEquals(AudioAttributes.USAGE_NOTIFICATION, v2.audioAttributes?.usage)

        val settingsIntent = VoiceCallNotifications.buildMissedChannelSettingsIntent(
            packageName = app.packageName,
            revision = host.missedVoiceCallChannelRevision.value,
        )
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent.action)
        assertEquals("voice_missed_call_v2", settingsIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        // showMissedCall(app, call) with default args posts to the active rotated channel revision.
        val call = IncomingVoiceCall(
            callId = "missed-1",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "Bob",
        )
        assertTrue(VoiceCallNotifications.showMissedCall(app, call))
        val posted = shadowNm.getNotification(VoiceCallNotifications.missedCallNotificationId(call.sessionId.toString()))
        assertNotNull(posted)
        assertEquals("voice_missed_call_v2", posted.channelId)

        // Silent tone + backup/reset/undo sync.
        host.setMissedVoiceCallTone(Prefs.NOTIFICATION_TONE_SILENT)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(3, host.missedVoiceCallChannelRevision.value)
        assertNull(nm.getNotificationChannel("voice_missed_call_v3")?.sound)

        host.setNotifyMissedVoiceCalls(false)
        val exportedJson = host.exportSettingsBackupJson(setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(exportedJson.contains("notify_missed_voice_calls"))
        assertTrue(exportedJson.contains("notify_tone_voice_missed_call"))
        assertFalse(exportedJson.contains("notify_channel_rev_"))

        val rollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(host.notifyMissedVoiceCalls.value)
        assertNull(host.missedVoiceCallToneUri.value)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(4, host.missedVoiceCallChannelRevision.value)
        assertEquals(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
            nm.getNotificationChannel("voice_missed_call_v4")?.sound,
        )

        host.restoreSettingsRollback(rollback)
        assertFalse(host.notifyMissedVoiceCalls.value)
        assertEquals(Prefs.NOTIFICATION_TONE_SILENT, host.missedVoiceCallToneUri.value)
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(5, host.missedVoiceCallChannelRevision.value)
        assertNull(nm.getNotificationChannel("voice_missed_call_v5")?.sound)
    }
}

@RunWith(RobolectricTestRunner::class)
class RadarImportanceMigrationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Config(application = Application::class)
    @Test
    fun legacyRadarAlertsLowImportanceMigratesOncePreservesSettingsAndRespectsLaterOverrides() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val prefs = Prefs(app)

        // Simulate a legacy install upgrading to the new app version:
        // radar_alerts_v1 exists at IMPORTANCE_LOW with custom vibration and DND, and migration flag is unset.
        val customPattern = longArrayOf(0L, 120L, 80L, 240L)
        val legacyRadarV1 = NotificationChannel(
            BackgroundNotificationChannel.RADAR_ALERTS.versionedChannelId(1),
            "Radar Presence",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            enableVibration(true)
            vibrationPattern = customPattern
            setShowBadge(false)
        }
        nm.createNotificationChannel(legacyRadarV1)
        assertTrue(nm.getNotificationChannel("radar_alerts_v1")!!.shouldVibrate())
        assertFalse(prefs.notifyRadarImportanceMigrated)

        // First startup / channel registration migrates radar_alerts_v1 -> radar_alerts_v2 at IMPORTANCE_DEFAULT.
        val host = ViewerHost(app, prefs)
        host.backgroundNotifications.ensureChannelsRegistered()

        assertTrue(host.prefs.notifyRadarImportanceMigrated)
        assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.RADAR_ALERTS])
        assertEquals(2, host.prefs.notificationChannelRevision(BackgroundNotificationChannel.RADAR_ALERTS.channelId))
        assertNull("Legacy radar_alerts_v1 must be deleted after migration", nm.getNotificationChannel("radar_alerts_v1"))

        val migratedV2 = nm.getNotificationChannel("radar_alerts_v2")
        assertNotNull("Migrated radar_alerts_v2 channel must exist", migratedV2)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, migratedV2!!.importance)
        assertTrue("Vibration setting must be preserved across migration", migratedV2.shouldVibrate())
        assertArrayEquals(customPattern, migratedV2.vibrationPattern)
        assertFalse("Badge setting must remain false", migratedV2.canShowBadge())

        // Re-running channel registration must be idempotent and not rotate again.
        host.backgroundNotifications.ensureChannelsRegistered()
        assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.RADAR_ALERTS])
        assertNull(nm.getNotificationChannel("radar_alerts_v3"))

        // User explicitly lowers radar_alerts_v2 importance to IMPORTANCE_LOW in Android OS Settings.
        migratedV2.importance = NotificationManager.IMPORTANCE_LOW
        nm.createNotificationChannel(migratedV2)
        assertEquals(NotificationManager.IMPORTANCE_LOW, nm.getNotificationChannel("radar_alerts_v2")?.importance)

        // Later tone rotation must respect the user's OS importance override (IMPORTANCE_LOW).
        host.setNotificationTone(
            BackgroundNotificationChannel.RADAR_ALERTS,
            "content://media/internal/audio/media/42",
        )
        runBlocking { host.awaitPendingToneRotations() }
        assertEquals(3, host.notificationChannelRevisions.value[BackgroundNotificationChannel.RADAR_ALERTS])
        assertNull(nm.getNotificationChannel("radar_alerts_v2"))
        val rotatedV3 = nm.getNotificationChannel("radar_alerts_v3")
        assertNotNull(rotatedV3)
        assertEquals(NotificationManager.IMPORTANCE_LOW, rotatedV3!!.importance)
        assertTrue(rotatedV3.shouldVibrate())
    }

    @Test
    fun activeChannelCanBypassDndReflectsLiveOsChannelStateAcrossAllChannelTypes() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app, Prefs(app))
        val nm = app.getSystemService(NotificationManager::class.java)!!
        host.backgroundNotifications.ensureChannelsRegistered()
        VoiceCallNotifications.ensureChannels(
            context = app,
            nm = nm,
            incomingRevision = host.incomingVoiceCallChannelRevision.value,
            missedRevision = host.missedVoiceCallChannelRevision.value,
        )
        UpdateNotifications.ensureChannel(
            context = app,
            revision = host.appUpdatesChannelRevision.value,
        )

        // Reset Robolectric's initial programmatic setBypassDnd(true) on newly created VIP voice channels
        // to simulate real Android where OS channel settings control DND override.
        nm.getNotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(
                host.incomingVoiceCallChannelRevision.value,
                isVipCaller = true,
            ),
        )!!.apply {
            setBypassDnd(false)
            nm.createNotificationChannel(this)
        }
        nm.getNotificationChannel(
            VoiceCallNotifications.missedCallChannelId(
                host.missedVoiceCallChannelRevision.value,
                isVipCaller = true,
            ),
        )!!.apply {
            setBypassDnd(false)
            nm.createNotificationChannel(this)
        }

        assertFalse(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM))
        assertFalse(host.activeIncomingVoiceCallChannelCanBypassDnd())
        assertFalse(host.activeVipIncomingVoiceCallChannelCanBypassDnd())
        assertFalse(host.activeChannelKeyCanBypassDnd(Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID))
        assertFalse(host.activeMissedVoiceCallChannelCanBypassDnd())
        assertFalse(host.activeVipMissedVoiceCallChannelCanBypassDnd())
        assertFalse(host.activeChannelKeyCanBypassDnd(Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID))
        assertFalse(host.activeAppUpdatesChannelCanBypassDnd())

        // Enabling DND override only on VIP voice channels must trigger incoming/missed voice DND guards.
        nm.getNotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(
                host.incomingVoiceCallChannelRevision.value,
                isVipCaller = true,
            ),
        )!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }
        nm.getNotificationChannel(
            VoiceCallNotifications.missedCallChannelId(
                host.missedVoiceCallChannelRevision.value,
                isVipCaller = true,
            ),
        )!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }
        assertTrue(host.activeIncomingVoiceCallChannelCanBypassDnd())
        assertTrue(host.activeVipIncomingVoiceCallChannelCanBypassDnd())
        assertTrue(host.activeChannelKeyCanBypassDnd(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID))
        assertTrue(host.activeChannelKeyCanBypassDnd(Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID))
        assertTrue(host.activeMissedVoiceCallChannelCanBypassDnd())
        assertTrue(host.activeVipMissedVoiceCallChannelCanBypassDnd())
        assertTrue(host.activeChannelKeyCanBypassDnd(Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID))
        assertTrue(host.activeChannelKeyCanBypassDnd(Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID))

        // Reset VIP voice DND override and verify standard voice channels also trigger DND checks independently.
        nm.getNotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(
                host.incomingVoiceCallChannelRevision.value,
                isVipCaller = true,
            ),
        )!!.apply {
            setBypassDnd(false)
            nm.createNotificationChannel(this)
        }
        nm.getNotificationChannel(
            VoiceCallNotifications.missedCallChannelId(
                host.missedVoiceCallChannelRevision.value,
                isVipCaller = true,
            ),
        )!!.apply {
            setBypassDnd(false)
            nm.createNotificationChannel(this)
        }
        assertFalse(host.activeVipIncomingVoiceCallChannelCanBypassDnd())
        assertFalse(host.activeVipMissedVoiceCallChannelCanBypassDnd())

        val vipRevision = host.notificationChannelRevisions.value[BackgroundNotificationChannel.VIP_FRIEND_IM] ?: 1
        nm.getNotificationChannel(BackgroundNotificationChannel.VIP_FRIEND_IM.versionedChannelId(vipRevision))!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }
        nm.getNotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(host.incomingVoiceCallChannelRevision.value),
        )!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }
        nm.getNotificationChannel(
            VoiceCallNotifications.missedCallChannelId(host.missedVoiceCallChannelRevision.value),
        )!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }
        nm.getNotificationChannel(
            UpdateNotifications.channelId(host.appUpdatesChannelRevision.value),
        )!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }

        assertTrue(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM))
        assertTrue(host.activeChannelKeyCanBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM.channelId))
        assertTrue(host.activeIncomingVoiceCallChannelCanBypassDnd())
        assertTrue(host.activeChannelKeyCanBypassDnd(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID))
        assertFalse(host.activeChannelKeyCanBypassDnd(Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID))
        assertTrue(host.activeMissedVoiceCallChannelCanBypassDnd())
        assertTrue(host.activeChannelKeyCanBypassDnd(Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID))
        assertFalse(host.activeChannelKeyCanBypassDnd(Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID))
        assertTrue(host.activeAppUpdatesChannelCanBypassDnd())
        assertTrue(host.activeChannelKeyCanBypassDnd(Prefs.APP_UPDATES_TONE_CHANNEL_ID))
        assertFalse(host.activeChannelCanBypassDnd(BackgroundNotificationChannel.GROUP_CHAT))
    }

    @Test
    fun vipVoiceSettingsIntentsTargetMatchingVersionedVipChannelsAndSoundMatchDetectsVipMismatch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)!!

        val stdIncomingIntent = VoiceCallNotifications.buildIncomingChannelSettingsIntent(
            packageName = app.packageName,
            revision = 4,
        )
        val vipIncomingIntent = VoiceCallNotifications.buildIncomingChannelSettingsIntent(
            packageName = app.packageName,
            revision = 4,
            isVipCaller = true,
        )
        val stdMissedIntent = VoiceCallNotifications.buildMissedChannelSettingsIntent(
            packageName = app.packageName,
            revision = 3,
        )
        val vipMissedIntent = VoiceCallNotifications.buildMissedChannelSettingsIntent(
            packageName = app.packageName,
            revision = 3,
            isVipCaller = true,
        )

        assertEquals("voice_incoming_call_v4", stdIncomingIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals("voice_vip_incoming_call_v4", vipIncomingIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals("voice_missed_call_v3", stdMissedIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals("voice_vip_missed_call_v3", vipMissedIntent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

        // Standard incoming & missed channels are silent (matching Prefs.NOTIFICATION_TONE_SILENT),
        // while VIP channels still have a non-null ringtone/notification sound -> sound match must return false.
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(4, isVipCaller = false),
                "Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setSound(null, null) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.incomingCallChannelId(4, isVipCaller = true),
                "VIP Incoming Voice Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(
                    Settings.System.DEFAULT_RINGTONE_URI,
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .build(),
                )
            },
        )
        assertFalse(
            VoiceCallNotifications.currentIncomingCallChannelSoundMatches(
                context = app,
                revision = 4,
                expectedToneUri = Prefs.NOTIFICATION_TONE_SILENT,
            ),
        )

        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.missedCallChannelId(3, isVipCaller = false),
                "Missed Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setSound(null, null) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.missedCallChannelId(3, isVipCaller = true),
                "VIP Missed Voice Calls",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                setSound(
                    Settings.System.DEFAULT_NOTIFICATION_URI,
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                        .build(),
                )
            },
        )
        assertFalse(
            VoiceCallNotifications.currentMissedCallChannelSoundMatches(
                context = app,
                revision = 3,
                expectedToneUri = Prefs.NOTIFICATION_TONE_SILENT,
            ),
        )
    }

    @Config(application = Application::class)
    @Test
    fun legacyRadarAlertsMigrationPreservesSilentToneWhenConfigured() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val prefs = Prefs(app)
        prefs.setNotificationToneUri(BackgroundNotificationChannel.RADAR_ALERTS.channelId, Prefs.NOTIFICATION_TONE_SILENT)

        val legacyRadarV1 = NotificationChannel(
            BackgroundNotificationChannel.RADAR_ALERTS.versionedChannelId(1),
            "Radar Presence",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            setShowBadge(false)
        }
        nm.createNotificationChannel(legacyRadarV1)

        val host = ViewerHost(app, prefs)
        host.backgroundNotifications.ensureChannelsRegistered()

        assertTrue(prefs.notifyRadarImportanceMigrated)
        assertEquals(2, host.notificationChannelRevisions.value[BackgroundNotificationChannel.RADAR_ALERTS])
        assertNull(nm.getNotificationChannel("radar_alerts_v1"))
        val migratedV2 = nm.getNotificationChannel("radar_alerts_v2")
        assertNotNull(migratedV2)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, migratedV2!!.importance)
        assertNull("Explicitly silent RADAR_ALERTS tone must keep null sound after migration", migratedV2.sound)
    }
}

@RunWith(RobolectricTestRunner::class)
class ChatDirectReplyReceiverBlockedRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun receiverPostsRedactedBlockedNotificationWhenPrivacyShieldActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)

        app.host.setPrivacyShieldManualEnabled(true)

        val peerId = UUID.randomUUID()
        val intent = ChatDirectReply.createReplyIntent(
            context = app,
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Alice"),
            notificationId = 2201,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val remoteInput = RemoteInput.Builder(ChatDirectReply.KEY_TEXT_REPLY).build()
        val results = Bundle().apply {
            putCharSequence(ChatDirectReply.KEY_TEXT_REPLY, "Secret reply")
        }
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, results)

        ChatDirectReplyReceiver().onReceive(app, intent)
        runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

        val posted = shadowNm.getNotification(2201)
        assertNotNull("Blocked notification should be posted to clear RemoteInput spinner", posted)
        assertEquals(Notification.CATEGORY_ERROR, posted.category)
        assertTrue(posted.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertTrue(posted.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(
            app.getString(ViewerHostR.string.privacy_shield_redacted_chat_sender),
            posted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            app.getString(ViewerHostR.string.notif_direct_reply_blocked_text),
            posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        assertTrue(
            "Blocked notification must not keep RemoteInput actions",
            posted.actions.orEmpty().none { !it.remoteInputs.isNullOrEmpty() },
        )
    }

    @Test
    fun receiverPostsBlockedNotificationWhenRlvaBlocksSendIm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)

        app.host.setPrivacyShieldManualEnabled(false)
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@sendim=n")

        val peerId = UUID.randomUUID()
        val intent = ChatDirectReply.createReplyIntent(
            context = app,
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Alice"),
            notificationId = 2202,
            channelId = BackgroundNotificationChannel.PRIVATE_IM.channelId,
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val remoteInput = RemoteInput.Builder(ChatDirectReply.KEY_TEXT_REPLY).build()
        val results = Bundle().apply {
            putCharSequence(ChatDirectReply.KEY_TEXT_REPLY, "Blocked by RLVa")
        }
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, results)

        ChatDirectReplyReceiver().onReceive(app, intent)
        runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

        val posted = shadowNm.getNotification(2202)
        assertNotNull("Blocked notification should be posted to clear RemoteInput spinner", posted)
        assertEquals(Notification.CATEGORY_ERROR, posted.category)
        assertTrue(posted.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertTrue(posted.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals("Alice", posted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals(
            app.getString(ViewerHostR.string.notif_direct_reply_blocked_text),
            posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        assertTrue(
            "Blocked notification must not keep RemoteInput actions",
            posted.actions.orEmpty().none { !it.remoteInputs.isNullOrEmpty() },
        )
    }

    @Test
    fun postSummaryRedactsInboxLinesWhenPrivacyShieldActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)

        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
            isPrivacyShieldActive = { true },
        )
        val summarySnapshot = UnreadSummarySnapshot(
            notificationId = NotificationIdAllocator.SUMMARY_NOTIFICATION_ID,
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            totalUnreadCount = 3,
            conversationCount = 2,
            inboxLines = listOf("Alice (2): Secret passphrase", "Bob: Private coordinates"),
            deepLink = NotificationDeepLink(
                destination = NotificationDestination.PRIVATE_IM,
                targetId = UUID.randomUUID(),
                displayName = "Alice",
            ),
        )

        poster.postSummary(summarySnapshot)

        val posted = shadowNm.getNotification(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID)
        assertNotNull("Summary notification must be posted", posted)
        val expectedBody = app.getString(ViewerHostR.string.privacy_shield_redacted_notification_body)
        assertEquals(expectedBody, posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        val inboxLines = posted.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.map { it.toString() }
            .orEmpty()
        assertEquals(listOf(expectedBody, expectedBody), inboxLines)
        assertEquals(3, posted.number)
    }

    @Test
    fun cancelNonForegroundActiveNotificationsPreservesForegroundServiceNotificationId() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)

        val fgNotification = Notification.Builder(app, "connection")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Connected")
            .build()
        val imNotification = Notification.Builder(app, "private_im_v1")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Alice")
            .setContentText("Secret")
            .build()
        val summaryNotification = Notification.Builder(app, "private_im_v1")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("1 unread")
            .setGroupSummary(true)
            .build()

        nm.notify(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID, fgNotification)
        nm.notify(NotificationIdAllocator.DYNAMIC_START_ID, imNotification)
        nm.notify(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID, summaryNotification)

        cancelNonForegroundActiveNotifications(app)

        assertNotNull(
            "Foreground service notification ID 1 must never be cancelled",
            shadowNm.getNotification(NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID),
        )
        assertNull(
            "Active IM notification must be cancelled when Privacy Shield enables without ViewerHost",
            shadowNm.getNotification(NotificationIdAllocator.DYNAMIC_START_ID),
        )
        assertNull(
            "Active summary notification must be cancelled when Privacy Shield enables without ViewerHost",
            shadowNm.getNotification(NotificationIdAllocator.SUMMARY_NOTIFICATION_ID),
        )
    }

    @Test
    fun postConversationSetsSilentOnOpenBubbleWhilePreservingBubbleMetadataAndShortcutId() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)
        val poster = AndroidBackgroundNotificationPoster(
            context = app,
            channelConfigProvider = { BackgroundNotificationChannelConfig() },
        )

        val peerId = UUID.randomUUID()
        val normalSnapshot = UnreadConversationSnapshot(
            conversationKey = BackgroundNotificationManager.privateImKey(peerId),
            notificationId = 2301,
            baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
            deliveryChannel = BackgroundNotificationChannel.PRIVATE_IM,
            title = "Alice",
            deepLink = NotificationDeepLink(NotificationDestination.PRIVATE_IM, peerId, "Alice"),
            totalUnreadCount = 1,
            inboxLines = listOf("Hello there"),
            latestLine = "Hello there",
            latestTimestampMs = 1_000L,
            replyPeerId = peerId,
            replySessionId = peerId,
            suppressBubbleNotification = false,
        )
        poster.postConversation(normalSnapshot, onlyAlertOnce = false, silent = false)
        val normalNotif = shadowNm.getNotification(2301)
        assertNotNull("Expected normal conversation notification", normalNotif)
        assertEquals(Notification.GROUP_ALERT_CHILDREN, normalNotif.groupAlertBehavior)
        assertEquals(0, normalNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        assertEquals("conv_im_$peerId", normalNotif.shortcutId)
        assertNotNull("Normal IM must retain BubbleMetadata", normalNotif.bubbleMetadata)

        val openBubbleSnapshot = normalSnapshot.copy(
            notificationId = 2302,
            totalUnreadCount = 0,
            suppressBubbleNotification = true,
        )
        poster.postConversation(openBubbleSnapshot, onlyAlertOnce = true, silent = true)
        val openBubbleNotif = shadowNm.getNotification(2302)
        assertNotNull("Expected open-bubble conversation notification", openBubbleNotif)
        assertEquals(
            "setSilent(true) must override child groupAlertBehavior to GROUP_ALERT_SUMMARY on API 26+",
            Notification.GROUP_ALERT_SUMMARY,
            openBubbleNotif.groupAlertBehavior,
        )
        assertTrue(openBubbleNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals("conv_im_$peerId", openBubbleNotif.shortcutId)
        assertNotNull("Silent open-bubble post must retain BubbleMetadata", openBubbleNotif.bubbleMetadata)
        assertTrue(
            "Open-bubble metadata must suppress shade chrome",
            openBubbleNotif.bubbleMetadata!!.isNotificationSuppressed,
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ChatDirectReplyReceiverFallbackRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun receiverWithoutLinkpointAppHostReadsPersistedRevisionsFromPrefsAndNeverCreatesV1() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)

        // Seed Prefs as if PRIVATE_IM was rotated to v3 in an earlier process
        val prefs = Prefs(app)
        prefs.setNotificationChannelRevision(BackgroundNotificationChannel.PRIVATE_IM.channelId, 3)
        prefs.setNotificationToneUri(
            BackgroundNotificationChannel.PRIVATE_IM.channelId,
            "content://media/internal/audio/media/123",
        )

        val peerId = UUID.randomUUID()
        val intent = ChatDirectReply.createReplyIntent(
            context = app,
            target = DirectReplyTarget.PrivateIm(peerId = peerId, sessionId = peerId, peerName = "Bob"),
            notificationId = 2199,
            channelId = "private_im_v1",
            groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
        )
        val remoteInput = RemoteInput.Builder(ChatDirectReply.KEY_TEXT_REPLY).build()
        val results = Bundle().apply {
            putCharSequence(ChatDirectReply.KEY_TEXT_REPLY, "Still here!")
        }
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, results)

        // Application is plain android.app.Application (not LinkpointApp), so host is unavailable
        ChatDirectReplyReceiver().onReceive(app as Context, intent)
        runBlocking { ChatDirectReplyReceiver.awaitPendingWorkForTesting() }

        val posted = shadowNm.getNotification(2199)
        assertNotNull("Disconnected fallback notification should be posted", posted)
        assertEquals("private_im_v3", posted.channelId)
        assertNull("Fallback poster must never register stale private_im_v1", nm.getNotificationChannel("private_im_v1"))
        assertNotNull("Fallback poster must register active private_im_v3", nm.getNotificationChannel("private_im_v3"))
    }
}
