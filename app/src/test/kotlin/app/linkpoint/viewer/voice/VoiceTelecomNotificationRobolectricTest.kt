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
    fun `ensureChannels registers VIP incoming and missed channels with bypassDnd enabled and routes VIP notifications`() {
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
        assertTrue("VIP incoming channel must bypass DND on creation", vipIncoming.canBypassDnd())
        assertFalse("Standard missed channel must not bypass DND by default", stdMissed.canBypassDnd())
        assertTrue("VIP missed channel must bypass DND on creation", vipMissed.canBypassDnd())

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
}
