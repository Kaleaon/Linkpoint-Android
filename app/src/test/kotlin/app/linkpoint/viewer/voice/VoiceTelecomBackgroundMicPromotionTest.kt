package app.linkpoint.viewer.voice

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestSignal
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerService
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral tests verifying background Jetpack `core-telecom` `onAnswer` microphone foreground
 * service promotion across [ViewerService] and [app.linkpoint.viewer.ViewerHost]:
 * - Background Telecom answers dismiss `incomingCallRinging` and promote
 *   `FOREGROUND_SERVICE_TYPE_MICROPHONE` without launching any activity.
 * - Background Telecom promotion is scoped to `FOREGROUND_SERVICE_TYPE_MICROPHONE` only and never
 *   adds `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` without foreground eligibility.
 * - Missing `RECORD_AUDIO` permission or timed-out microphone FGS prevents background promotion.
 * - Ending the call demotes `FOREGROUND_SERVICE_TYPE_MICROPHONE` via
 *   [ViewerService.computeBackgroundDemotedForegroundServiceType].
 * - OS rejection (`SecurityException` or `ForegroundServiceStartNotAllowedException`) falls back
 *   cleanly without crashing and still promotes when `onActivityStarted()` runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class VoiceTelecomBackgroundMicPromotionTest {

    private class RecordingViewerService(
        var fakeSdkInt: Int = Build.VERSION_CODES.VANILLA_ICE_CREAM,
        var fakeHasMicPerm: Boolean = true,
    ) : ViewerService() {
        val foregroundCalls = mutableListOf<Pair<Int, Int>>()
        val activitySignal = TestSignal()
        val inPlacePosts = mutableListOf<String>()
        val loggedWarnings = mutableListOf<String>()
        var cancelIncomingCallCount = 0
        var startForegroundThrower: ((Int, Int) -> Throwable?)? = null

        override fun currentSdkInt(): Int = fakeSdkInt

        override fun hasRecordAudioPermission(): Boolean = fakeHasMicPerm

        override fun buildNotification(
            context: Context,
            statusText: String,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
        ): Notification = Notification()

        override fun startForegroundCompat(
            notificationId: Int,
            notification: Notification,
            fgsType: Int,
        ) {
            val err = startForegroundThrower?.invoke(notificationId, fgsType)
            if (err != null) throw err
            foregroundCalls += notificationId to fgsType
            activitySignal.signal()
        }

        override fun postNotificationInPlace(notification: Notification) {
            inPlacePosts += lastStatusText
        }

        override fun cancelIncomingCallNotification() {
            cancelIncomingCallCount++
        }

        override fun cancelMediaNotification() = Unit

        override fun releaseMediaSession() = Unit

        override fun releaseLocks() = Unit

        override fun publishOfflinePresence() = Unit

        override fun syncWifiLock() = Unit

        override fun logWarning(message: String, error: Throwable?) {
            loggedWarnings += message
        }
    }

    @Before
    fun setUp() {
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
    }

    @After
    fun tearDown() {
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
    }

    private fun startRunningService(
        sdkInt: Int = Build.VERSION_CODES.VANILLA_ICE_CREAM,
        hasMicPerm: Boolean = true,
        initialFgsType: Int = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
    ): RecordingViewerService = RecordingViewerService(
        fakeSdkInt = sdkInt,
        fakeHasMicPerm = hasMicPerm,
    ).apply {
        currentFgsType = initialFgsType
        ViewerService.isRunning = true
        ViewerService.activeInstance = this
    }

    private fun sampleIncomingCall(callId: String = "telecom-call-1"): IncomingVoiceCall = IncomingVoiceCall(
        callId = callId,
        sessionId = UUID.randomUUID(),
        callerId = UUID.randomUUID(),
        callerName = "Alice Resident",
        sessionName = "Alice Resident",
        isGroupCall = false,
    )

    @Test
    fun `computeBackgroundTelecomMicrophonePromotionType promotes microphone only and never adds mediaPlayback`() {
        val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
        val desiredWithMediaAndMic = base or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        // Background answer with mediaActive = true when mediaPlayback was NOT previously held:
        // promotes microphone ONLY and does not add mediaPlayback.
        val micOnly = ViewerService.computeBackgroundTelecomMicrophonePromotionType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            currentFgsType = base,
            desiredFgsType = desiredWithMediaAndMic,
            baseFgsType = base,
        )
        assertEquals(base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, micOnly)
        assertEquals(0, (micOnly ?: 0) and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)

        // When mediaPlayback was ALREADY held from foreground, keep it while adding microphone.
        val keepingExistingMedia = ViewerService.computeBackgroundTelecomMicrophonePromotionType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            currentFgsType = base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            desiredFgsType = desiredWithMediaAndMic,
            baseFgsType = base,
        )
        assertEquals(desiredWithMediaAndMic, keepingExistingMedia)

        // Android 11 (API 30) promotes microphone with baseFgsType = 0.
        val api30 = ViewerService.computeBackgroundTelecomMicrophonePromotionType(
            sdkInt = Build.VERSION_CODES.R,
            currentFgsType = 0,
            desiredFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            baseFgsType = 0,
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, api30)

        // Android 10 (API 29) has no microphone FGS type and does not promote mediaPlayback.
        val api29 = ViewerService.computeBackgroundTelecomMicrophonePromotionType(
            sdkInt = Build.VERSION_CODES.Q,
            currentFgsType = 0,
            desiredFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            baseFgsType = 0,
        )
        assertNull(api29)
    }

    @Test
    fun `background Telecom answer promotes microphone after dismissing incomingCallRinging and demotes on hang-up`() {
        val service = startRunningService()
        assertTrue(service.showIncomingCallInInstance(Notification()))
        assertTrue(service.incomingCallRinging)

        // Dismiss incoming call notification before requesting promotion.
        assertTrue(service.dismissIncomingCallInInstance())
        assertFalse(service.incomingCallRinging)
        service.foregroundCalls.clear()

        // Background Telecom answer with mediaActive = true promotes MICROPHONE only.
        service.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = true,
            mediaActive = true,
            nowPlaying = "Parcel Radio",
            foregroundEligible = false,
            allowBackgroundMicrophonePromotion = true,
            voiceConnecting = true,
            voiceCallLabel = "Alice Resident",
        )
        val expectedMicType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        assertEquals(expectedMicType, service.currentFgsType)
        assertEquals(0, service.currentFgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        assertEquals(listOf(ViewerService.NOTIFICATION_ID to expectedMicType), service.foregroundCalls)

        // Subsequent ordinary background voice state update (CONNECTED) keeps MICROPHONE active
        // without calling startForeground again or adding MEDIA_PLAYBACK.
        service.foregroundCalls.clear()
        service.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = true,
            mediaActive = true,
            nowPlaying = "Parcel Radio",
            foregroundEligible = false,
            allowBackgroundMicrophonePromotion = false,
            voiceConnecting = false,
            voiceCallLabel = "Alice Resident",
        )
        assertEquals(expectedMicType, service.currentFgsType)
        assertTrue("Connected background update should post in place without re-promoting", service.foregroundCalls.isEmpty())
        assertTrue(service.inPlacePosts.isNotEmpty())

        // Hang-up in the background demotes MICROPHONE back to REMOTE_MESSAGING.
        service.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
            allowBackgroundMicrophonePromotion = false,
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, service.currentFgsType)
        assertEquals(
            listOf(ViewerService.NOTIFICATION_ID to ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING),
            service.foregroundCalls,
        )
    }

    @Test
    fun `background Telecom answer respects missing RECORD_AUDIO permission and timed-out microphone`() {
        // Case 1: RECORD_AUDIO permission missing -> must not promote MICROPHONE.
        val noPermService = startRunningService(hasMicPerm = false)
        noPermService.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = true,
            mediaActive = true,
            nowPlaying = "Parcel Radio",
            foregroundEligible = false,
            allowBackgroundMicrophonePromotion = true,
            voiceConnecting = true,
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, noPermService.currentFgsType)
        assertTrue(noPermService.foregroundCalls.isEmpty())

        // Case 2: Microphone FGS already timed out in background -> must not re-promote MICROPHONE.
        val timedOutService = startRunningService(hasMicPerm = true)
        timedOutService.timedOutFgsTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        timedOutService.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
            allowBackgroundMicrophonePromotion = true,
            voiceConnecting = true,
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, timedOutService.currentFgsType)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, timedOutService.timedOutFgsTypes)
        assertTrue(timedOutService.foregroundCalls.isEmpty())
    }

    @Test
    fun `background Telecom promotion falls back cleanly on SecurityException and ForegroundServiceStartNotAllowedException`() {
        val service = startRunningService()
        service.startForegroundThrower = { _, fgsType ->
            if ((fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0) {
                SecurityException("OEM denied background microphone FGS promotion")
            } else {
                null
            }
        }

        service.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
            allowBackgroundMicrophonePromotion = true,
            voiceConnecting = true,
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, service.currentFgsType)
        assertTrue(ViewerService.isRunning)
        assertTrue(service.loggedWarnings.any { it.contains("fell back") })

        // Also test ForegroundServiceStartNotAllowedException (Android 12+ IllegalStateException).
        val bgBlockedService = startRunningService()
        bgBlockedService.startForegroundThrower = { _, fgsType ->
            if ((fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0) {
                ForegroundServiceStartNotAllowedException("Background microphone FGS start not allowed")
            } else {
                null
            }
        }
        bgBlockedService.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
            allowBackgroundMicrophonePromotion = true,
            voiceConnecting = true,
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, bgBlockedService.currentFgsType)
        assertTrue(ViewerService.isRunning)

        // Once the app returns to foreground, promotion succeeds.
        bgBlockedService.startForegroundThrower = null
        bgBlockedService.updateVoiceAndMediaInInstance(
            statusText = "Connected",
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = true,
            voiceConnecting = false,
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            bgBlockedService.currentFgsType,
        )
    }

    @Test
    fun `ViewerHost background Telecom answer promotes microphone without launching activity and foreground return recovers from OS rejection`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val sessionStateField = host.session.javaClass.getDeclaredField("_state")
        sessionStateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val sessionState = sessionStateField.get(host.session) as MutableStateFlow<ConnectionState>
        val originalState = sessionState.value
        val service = startRunningService()
        var startedActivity = false
        try {
            sessionState.value = ConnectionState.CONNECTED
            assertFalse("Host should start backgrounded", host.appInForeground.value)

            // 1. Incoming call is ringing on ViewerService in the background.
            val call = sampleIncomingCall("telecom-bg-1")
            host.session.voice.onIncomingCallInvite(call)
            assertTrue(service.showIncomingCallInInstance(Notification()))
            assertTrue(service.incomingCallRinging)

            // Drain any unrelated started activities.
            val shadowApp = shadowOf(app)
            while (shadowApp.nextStartedActivity != null) {
                // drain
            }

            // 2. Telecom onAnswer invokes acceptIncomingVoiceCall with fromTelecomAnswer = true.
            host.acceptIncomingVoiceCall(call.callId, fromTelecomAnswer = true)
            shadowOf(app.mainLooper).idle()

            assertFalse("Incoming call ringing flag must be cleared before promotion", service.incomingCallRinging)
            service.activitySignal.awaitConditionBlocking(
                timeoutMs = 5_000L,
                what = "Background Telecom answer must promote FOREGROUND_SERVICE_TYPE_MICROPHONE " +
                    "(foregroundCalls=${service.foregroundCalls}, currentFgsType=${service.currentFgsType})",
            ) {
                service.foregroundCalls.any {
                    it.second == ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
            }
            assertNull(
                "Background Telecom answer must not launch VoiceCallAcceptActivity or MainActivity",
                shadowApp.nextStartedActivity,
            )

            // 3. Verify OS rejection during background Telecom answer does not crash and
            //    onActivityStarted() promotes microphone when the user opens Linkpoint.
            val rejectedCall = sampleIncomingCall("telecom-bg-rejected")
            service.currentFgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            service.startForegroundThrower = { _, fgsType ->
                if ((fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0) {
                    SecurityException("Blocked in background")
                } else {
                    null
                }
            }
            host.session.voice.onIncomingCallInvite(rejectedCall)
            host.acceptIncomingVoiceCall(rejectedCall.callId, fromTelecomAnswer = true)
            shadowOf(app.mainLooper).idle()

            assertEquals(
                "Rejected background promotion must fall back to remoteMessaging",
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                service.currentFgsType,
            )

            // Simulate call staying active while user opens Linkpoint -> onActivityStarted() promotes.
            val voiceStateField = host.session.voice.javaClass.getDeclaredField("_state")
            voiceStateField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val voiceState = voiceStateField.get(host.session.voice) as MutableStateFlow<VoiceSessionState>
            voiceState.value = VoiceSessionState.CONNECTED
            service.startForegroundThrower = null

            host.onActivityStarted()
            startedActivity = true
            shadowOf(app.mainLooper).idle()

            assertEquals(
                "onActivityStarted() must promote FOREGROUND_SERVICE_TYPE_MICROPHONE after background rejection",
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                service.currentFgsType,
            )

            // Clean up voice state.
            voiceState.value = VoiceSessionState.IDLE
        } finally {
            if (startedActivity) {
                host.onActivityStopped()
            }
            sessionState.value = originalState
        }
    }
}
