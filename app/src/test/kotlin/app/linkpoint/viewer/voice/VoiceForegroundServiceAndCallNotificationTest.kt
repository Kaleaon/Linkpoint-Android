package app.linkpoint.viewer.voice

import android.content.pm.ServiceInfo
import android.os.Build
import app.linkpoint.viewer.ViewerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class VoiceForegroundServiceAndCallNotificationTest {

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("Repository root not found")
    }

    @Test
    fun `microphone FGS promotes on Android 14 when voice active and RECORD_AUDIO granted`() {
        val state = ViewerService.computeForegroundState(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = false,
            voiceCallLabel = "Alice Resident",
            mediaActive = false,
            nowPlaying = null,
            statusText = null,
            hasRecordAudioPermission = true,
        )

        assertTrue(state.microphonePromoted)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            state.foregroundServiceType,
        )
        assertTrue(state.showVoiceCallActions)
        assertEquals("Mute", state.muteActionLabel)
        assertEquals("Alice Resident", state.contentTitle)
        assertEquals("Connected", state.contentText)
    }

    @Test
    fun `microphone FGS is guarded when RECORD_AUDIO permission is denied`() {
        val state = ViewerService.computeForegroundState(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = true,
            voiceCallLabel = "Spatial Voice",
            mediaActive = false,
            nowPlaying = null,
            statusText = null,
            hasRecordAudioPermission = false,
        )

        assertFalse(state.microphonePromoted)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, state.foregroundServiceType)
        assertEquals(0, state.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        assertTrue(state.showVoiceCallActions)
        assertEquals("Unmute", state.muteActionLabel)
        assertTrue(state.contentText.contains("Listen-only"))
    }

    @Test
    fun `microphone FGS demotes cleanly when voice call ends`() {
        val appliedTypes = mutableListOf<Int>()

        val activeType = ViewerService.resolveForegroundServiceType(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            voiceActive = true,
            mediaActive = false,
            hasRecordAudioPermission = true,
        )
        val promoted = ViewerService.applyForegroundServiceWithFallback(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            requestedFgsType = activeType,
        ) { appliedTypes += it }
        assertTrue((promoted and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0)

        val endedState = ViewerService.computeForegroundState(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            voiceCallLabel = null,
            mediaActive = false,
            nowPlaying = null,
            statusText = "Connected",
            hasRecordAudioPermission = true,
        )
        val demoted = ViewerService.applyForegroundServiceWithFallback(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            requestedFgsType = endedState.foregroundServiceType,
        ) { appliedTypes += it }

        assertFalse(endedState.microphonePromoted)
        assertFalse(endedState.showVoiceCallActions)
        assertNull(endedState.muteActionLabel)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, demoted)
        assertEquals(0, demoted and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        assertEquals(
            listOf(
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            ),
            appliedTypes,
        )
    }

    @Test
    fun `SecurityException on Android 14 microphone FGS falls back cleanly to non-microphone type`() {
        val startedTypes = mutableListOf<Int>()
        val requested = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        val applied = ViewerService.applyForegroundServiceWithFallback(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            requestedFgsType = requested,
        ) { fgsType ->
            if ((fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0) {
                throw SecurityException("Android 14+ microphone FGS denied")
            }
            startedTypes += fgsType
        }

        val expectedFallback = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        assertEquals(expectedFallback, applied)
        assertEquals(listOf(expectedFallback), startedTypes)
    }

    @Test
    fun `action dispatcher routes Accept, Reject, Mute, and Hang Up and dismisses ringing notification`() {
        val accepted = mutableListOf<String?>()
        val rejected = mutableListOf<String?>()
        var muteToggles = 0
        var hangUps = 0
        var dismissals = 0

        val dispatcher = VoiceCallActionDispatcher(
            onAccept = { accepted += it },
            onReject = { rejected += it },
            onToggleMute = { muteToggles++ },
            onHangUp = { hangUps++ },
            onDismissIncomingNotification = { dismissals++ },
        )

        assertTrue(dispatcher.dispatch(VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL, "call-1"))
        assertEquals(listOf("call-1"), accepted)
        assertEquals(1, dismissals)

        assertTrue(dispatcher.dispatch(VoiceCallNotifications.ACTION_REJECT_INCOMING_CALL, "call-2"))
        assertEquals(listOf("call-2"), rejected)
        assertEquals(2, dismissals)

        assertTrue(dispatcher.dispatch(VoiceCallNotifications.ACTION_TOGGLE_MUTE, null))
        assertEquals(1, muteToggles)
        assertEquals(2, dismissals)

        assertTrue(dispatcher.dispatch(VoiceCallNotifications.ACTION_HANG_UP, null))
        assertEquals(1, hangUps)
        assertEquals(2, dismissals)

        assertFalse(dispatcher.dispatch("com.example.UNKNOWN", null))
        assertFalse(dispatcher.dispatch(null, null))
    }

    @Test
    fun `AndroidManifest declares microphone FGS permissions, ViewerService type, and non-exported call receiver`() {
        val manifestFile = File(repoRoot(), "app/src/main/AndroidManifest.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)

        val permissions = mutableSetOf<String>()
        val permNodes = doc.getElementsByTagName("uses-permission")
        for (i in 0 until permNodes.length) {
            val name = permNodes.item(i).attributes?.getNamedItem("android:name")?.nodeValue
            if (name != null) permissions += name
        }
        assertTrue(permissions.contains("android.permission.FOREGROUND_SERVICE"))
        assertTrue(permissions.contains("android.permission.FOREGROUND_SERVICE_MICROPHONE"))
        assertTrue(permissions.contains("android.permission.RECORD_AUDIO"))
        assertTrue(permissions.contains("android.permission.POST_NOTIFICATIONS"))

        var viewerServiceFgsTypes: String? = null
        val services = doc.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val attrs = services.item(i).attributes
            if (attrs?.getNamedItem("android:name")?.nodeValue == ".ViewerService") {
                viewerServiceFgsTypes = attrs.getNamedItem("android:foregroundServiceType")?.nodeValue
            }
        }
        assertTrue(
            "ViewerService must declare microphone foregroundServiceType, found: $viewerServiceFgsTypes",
            viewerServiceFgsTypes?.split("|")?.contains("microphone") == true,
        )

        var receiverFound = false
        var receiverExported: String? = null
        val receivers = doc.getElementsByTagName("receiver")
        for (i in 0 until receivers.length) {
            val attrs = receivers.item(i).attributes
            if (attrs?.getNamedItem("android:name")?.nodeValue == ".voice.VoiceCallActionReceiver") {
                receiverFound = true
                receiverExported = attrs.getNamedItem("android:exported")?.nodeValue
            }
        }
        assertTrue("VoiceCallActionReceiver must be declared in AndroidManifest.xml", receiverFound)
        assertEquals("false", receiverExported)
    }
}
