package app.linkpoint.viewer.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerService
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class VoiceTelecomNotificationRobolectricTest {

    @After
    fun tearDown() {
        VoiceCallNotifications.clearTrackedNotificationsForTest()
    }

    @Test
    fun `active voice call notification uses CallStyle forOngoingCall`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val notification = ViewerService.createSessionNotification(
            context = context,
            statusText = null,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            voiceConnecting = false,
            voiceMuted = false,
            voiceSpeakerOn = false,
            voiceCallLabel = "Alice Resident",
            hasRecordAudioPermission = true,
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            canPostPromoted = false,
        )

        assertEquals(NotificationCompat.CATEGORY_CALL, notification.category)
        val template = notification.extras.getString(Notification.EXTRA_TEMPLATE)
        assertNotNull("Expected CallStyle template on ongoing call notification", template)
        assertTrue(
            "Expected CallStyle template, got $template",
            template.orEmpty().contains("CallStyle"),
        )
        val actions = notification.actions.orEmpty()
        assertTrue("Expected mute, speaker, and hang-up actions", actions.size >= 2)
    }

    @Test
    fun `rotateIncomingCallChannel keeps vibration disabled when prior channel has vibration off and non-null pattern`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm)
        val priorId = VoiceCallNotifications.incomingCallChannelId(revision = 1)
        val prior = NotificationChannel(priorId, "Incoming voice calls", NotificationManager.IMPORTANCE_HIGH).apply {
            vibrationPattern = longArrayOf(0L, 250L, 250L, 250L)
            enableVibration(false)
        }
        nm.createNotificationChannel(prior)
        val registeredPrior = nm.getNotificationChannel(priorId)
        assertNotNull(registeredPrior)
        assertFalse("Precondition: prior channel must have vibration disabled", registeredPrior.shouldVibrate())
        assertNotNull("Precondition: prior channel must have non-null vibrationPattern", registeredPrior.vibrationPattern)

        val nextId = VoiceCallNotifications.rotateIncomingCallChannel(
            context = context,
            previousRevision = 1,
            newRevision = 2,
            toneUri = null,
        )
        val rotated = nm.getNotificationChannel(nextId)
        assertNotNull(rotated)
        assertFalse("Rotating incoming call channel must keep vibration disabled", rotated.shouldVibrate())
    }

    @Test
    fun `rotateIncomingCallChannel preserves custom vibration pattern when prior channel has vibration enabled`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm)
        val expectedPattern = longArrayOf(0L, 150L, 100L, 150L)
        val priorId = VoiceCallNotifications.incomingCallChannelId(revision = 10)
        val prior = NotificationChannel(priorId, "Incoming voice calls", NotificationManager.IMPORTANCE_HIGH).apply {
            vibrationPattern = expectedPattern
            enableVibration(true)
        }
        nm.createNotificationChannel(prior)

        val nextId = VoiceCallNotifications.rotateIncomingCallChannel(
            context = context,
            previousRevision = 10,
            newRevision = 11,
            toneUri = null,
        )
        val rotated = nm.getNotificationChannel(nextId)
        assertNotNull(rotated)
        assertTrue("Rotating incoming call channel must keep vibration enabled", rotated.shouldVibrate())
        assertArrayEquals(expectedPattern, rotated.vibrationPattern)
    }

    @Test
    fun `ensureChannels registers VIP incoming and missed channels without forcing bypassDnd and routes VIP notifications`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm)

        VoiceCallNotifications.ensureChannels(
            context = context,
            nm = nm,
            incomingRevision = 2,
            missedRevision = 1,
        )

        val stdIncoming = nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = false))
        val vipIncoming = nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true))
        val stdMissed = nm.getNotificationChannel(VoiceCallNotifications.missedCallChannelId(1, isVipCaller = false))
        val vipMissed = nm.getNotificationChannel(VoiceCallNotifications.missedCallChannelId(1, isVipCaller = true))

        assertNotNull("Expected standard incoming channel", stdIncoming)
        assertNotNull("Expected VIP incoming channel", vipIncoming)
        assertNotNull("Expected standard missed channel", stdMissed)
        assertNotNull("Expected VIP missed channel", vipMissed)

        assertFalse("Standard incoming channel must not bypass DND by default", stdIncoming.canBypassDnd())
        assertFalse("VIP incoming channel must not call setBypassDnd(true) without policy access", vipIncoming.canBypassDnd())
        assertFalse("Standard missed channel must not bypass DND by default", stdMissed.canBypassDnd())
        assertFalse("VIP missed channel must not call setBypassDnd(true) without policy access", vipMissed.canBypassDnd())

        val vipCall = IncomingVoiceCall(
            callId = "vip-call-1",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "VIP Alice",
            isGroupCall = false,
        )

        val vipIncomingNotif = VoiceCallNotifications.buildIncomingCallNotification(
            context = context,
            call = vipCall,
            channelRevision = 2,
            isVipCaller = true,
        )
        assertEquals(
            VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true),
            vipIncomingNotif.channelId,
        )

        val stdIncomingNotif = VoiceCallNotifications.buildIncomingCallNotification(
            context = context,
            call = vipCall,
            channelRevision = 2,
            isVipCaller = false,
        )
        assertEquals(
            VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = false),
            stdIncomingNotif.channelId,
        )

        val vipFallbackNotif = VoiceCallNotifications.buildIncomingCallFallbackNotification(
            context = context,
            call = vipCall,
            channelRevision = 2,
            isVipCaller = true,
        )
        assertEquals(
            VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true),
            vipFallbackNotif.channelId,
        )

        val vipMissedNotif = VoiceCallNotifications.buildMissedCallNotification(
            context = context,
            call = vipCall,
            channelRevision = 1,
            isVipCaller = true,
        )
        assertEquals(
            VoiceCallNotifications.missedCallChannelId(1, isVipCaller = true),
            vipMissedNotif.channelId,
        )

        val stdMissedNotif = VoiceCallNotifications.buildMissedCallNotification(
            context = context,
            call = vipCall,
            channelRevision = 1,
            isVipCaller = false,
        )
        assertEquals(
            VoiceCallNotifications.missedCallChannelId(1, isVipCaller = false),
            stdMissedNotif.channelId,
        )
    }

    @Test
    fun `showIncomingCall and showMissedCall persist isVipCaller for refreshActiveNotifications`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm)
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)

        val vipCall = IncomingVoiceCall(
            callId = "vip-active-1",
            sessionId = UUID.randomUUID(),
            callerId = UUID.randomUUID(),
            callerName = "VIP Alice",
            isGroupCall = false,
        )

        assertTrue(
            VoiceCallNotifications.showIncomingCall(
                context = context,
                call = vipCall,
                channelRevision = 2,
                isVipCaller = true,
            ),
        )
        assertEquals(true, VoiceCallNotifications.activeIncomingCall?.isVipCaller)

        assertTrue(
            VoiceCallNotifications.showMissedCall(
                context = context,
                call = vipCall,
                channelRevision = 1,
                isVipCaller = true,
            ),
        )
        assertEquals(true, VoiceCallNotifications.activeMissedCalls[vipCall.sessionId.toString()]?.isVipCaller)

        VoiceCallNotifications.refreshActiveNotifications(context)

        val shadowNm = org.robolectric.Shadows.shadowOf(nm)
        val refreshedIncoming = shadowNm.getNotification(VoiceCallNotifications.NOTIFICATION_ID_INCOMING_CALL)
        assertNotNull("Expected refreshed incoming notification", refreshedIncoming)
        assertEquals(
            VoiceCallNotifications.incomingCallChannelId(2, isVipCaller = true),
            refreshedIncoming.channelId,
        )

        val missedId = VoiceCallNotifications.missedCallNotificationId(vipCall.sessionId.toString())
        val refreshedMissed = shadowNm.getNotification(missedId)
        assertNotNull("Expected refreshed missed notification", refreshedMissed)
        assertEquals(
            VoiceCallNotifications.missedCallChannelId(1, isVipCaller = true),
            refreshedMissed.channelId,
        )
    }

    @Test
    fun `ensureChannels seeds newly created VIP voice channels from existing standard voice channel settings`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm)

        val incomingPattern = longArrayOf(0L, 120L, 60L, 120L)
        val missedPattern = longArrayOf(0L, 80L, 40L, 80L)

        // Pre-create customized/blocked standard incoming and silent standard missed channels with no VIP channels yet.
        val existingIncoming = NotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(4, isVipCaller = false),
            "Incoming Voice Calls",
            NotificationManager.IMPORTANCE_NONE,
        ).apply {
            enableVibration(true)
            vibrationPattern = incomingPattern
            enableLights(true)
            lightColor = 0xFF112233.toInt()
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
            setSound(null, null)
        }
        val existingMissed = NotificationChannel(
            VoiceCallNotifications.missedCallChannelId(3, isVipCaller = false),
            "Missed Voice Calls",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            enableVibration(false)
            enableLights(true)
            lightColor = 0xFF445566.toInt()
            lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
            setShowBadge(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(existingIncoming)
        nm.createNotificationChannel(existingMissed)

        VoiceCallNotifications.ensureChannels(
            context = context,
            nm = nm,
            incomingRevision = 4,
            missedRevision = 3,
        )

        val vipIncoming = nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(4, isVipCaller = true))
        val vipMissed = nm.getNotificationChannel(VoiceCallNotifications.missedCallChannelId(3, isVipCaller = true))
        assertNotNull(vipIncoming)
        assertNotNull(vipMissed)

        assertEquals(NotificationManager.IMPORTANCE_NONE, vipIncoming!!.importance)
        assertTrue(vipIncoming.shouldVibrate())
        assertArrayEquals(incomingPattern, vipIncoming.vibrationPattern)
        assertTrue(vipIncoming.shouldShowLights())
        assertEquals(0xFF112233.toInt(), vipIncoming.lightColor)
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, vipIncoming.lockscreenVisibility)
        assertFalse(vipIncoming.canShowBadge())
        assertEquals(null, vipIncoming.sound)
        assertFalse(vipIncoming.canBypassDnd())

        assertEquals(NotificationManager.IMPORTANCE_LOW, vipMissed!!.importance)
        assertFalse(vipMissed.shouldVibrate())
        assertTrue(vipMissed.shouldShowLights())
        assertEquals(0xFF445566.toInt(), vipMissed.lightColor)
        assertEquals(android.app.Notification.VISIBILITY_SECRET, vipMissed.lockscreenVisibility)
        assertFalse(vipMissed.canShowBadge())
        assertEquals(null, vipMissed.sound)
        assertFalse(vipMissed.canBypassDnd())
    }

    @Test
    fun `VIP voice channel settings intents and canBypassDnd helpers reflect live OS channel state`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm)

        val vipIncomingIntent = VoiceCallNotifications.buildIncomingChannelSettingsIntent(
            packageName = context.packageName,
            revision = 5,
            isVipCaller = true,
        )
        assertEquals(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, vipIncomingIntent.action)
        assertEquals(
            VoiceCallNotifications.incomingCallChannelId(5, isVipCaller = true),
            vipIncomingIntent.getStringExtra(android.provider.Settings.EXTRA_CHANNEL_ID),
        )

        val vipMissedIntent = VoiceCallNotifications.buildMissedChannelSettingsIntent(
            packageName = context.packageName,
            revision = 6,
            isVipCaller = true,
        )
        assertEquals(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, vipMissedIntent.action)
        assertEquals(
            VoiceCallNotifications.missedCallChannelId(6, isVipCaller = true),
            vipMissedIntent.getStringExtra(android.provider.Settings.EXTRA_CHANNEL_ID),
        )

        VoiceCallNotifications.ensureChannels(
            context = context,
            nm = nm,
            incomingRevision = 5,
            missedRevision = 6,
        )
        assertFalse(VoiceCallNotifications.canIncomingCallChannelBypassDnd(context, revision = 5, isVipCaller = true))
        assertFalse(VoiceCallNotifications.canMissedCallChannelBypassDnd(context, revision = 6, isVipCaller = true))
        assertFalse(VoiceCallNotifications.canVipIncomingCallChannelAlertUnderDnd(context, revision = 5))

        // Simulate user enabling Override Do Not Disturb in Android settings.
        nm.getNotificationChannel(VoiceCallNotifications.incomingCallChannelId(5, isVipCaller = true))!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }
        nm.getNotificationChannel(VoiceCallNotifications.missedCallChannelId(6, isVipCaller = true))!!.apply {
            setBypassDnd(true)
            nm.createNotificationChannel(this)
        }

        assertTrue(VoiceCallNotifications.canIncomingCallChannelBypassDnd(context, revision = 5, isVipCaller = true))
        assertTrue(VoiceCallNotifications.canMissedCallChannelBypassDnd(context, revision = 6, isVipCaller = true))
        assertTrue(VoiceCallNotifications.canVipIncomingCallChannelAlertUnderDnd(context, revision = 5))

        // If the VIP incoming channel is blocked (IMPORTANCE_NONE), it must not alert under DND even if canBypassDnd is true.
        val blockedVipIncoming = NotificationChannel(
            VoiceCallNotifications.incomingCallChannelId(7, isVipCaller = true),
            "VIP Incoming Voice Calls",
            NotificationManager.IMPORTANCE_NONE,
        ).apply {
            setBypassDnd(true)
        }
        nm.createNotificationChannel(blockedVipIncoming)
        assertFalse(VoiceCallNotifications.canVipIncomingCallChannelAlertUnderDnd(context, revision = 7))
    }
}
