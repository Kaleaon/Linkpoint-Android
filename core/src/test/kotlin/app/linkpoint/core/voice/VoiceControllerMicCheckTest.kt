package app.linkpoint.core.voice

import app.linkpoint.core.FakeHttp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VoiceControllerMicCheckTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeMeterVoiceEngine : VoiceEngine {
        val meterFlow = MutableStateFlow(LocalMicMeterState.IDLE)
        override val localMicMeter: StateFlow<LocalMicMeterState> = meterFlow

        val appliedSettings = mutableListOf<VoiceProcessingSettings>()
        var startMicCheckCalls: Int = 0
        var stopMicCheckCalls: Int = 0
        var allowMicCheck: Boolean = true

        override fun createPeerConnection(iceServers: List<IceServerConfig>): VoicePeerConnection = throw UnsupportedOperationException("Not used in idle mic check test")

        override fun applyVoiceProcessing(settings: VoiceProcessingSettings) {
            appliedSettings += settings
        }

        override fun startMicCheck(): Boolean {
            startMicCheckCalls++
            if (!allowMicCheck) return false
            meterFlow.value = LocalMicMeterState(
                level = 0.42f,
                clipping = false,
                tuningActive = true,
                capturing = true,
            )
            return true
        }

        override fun stopMicCheck() {
            stopMicCheckCalls++
            meterFlow.value = LocalMicMeterState.IDLE
        }
    }

    @Test
    fun mirrorsEngineMicMeterAndForwardsMicCheckAndIdleGainUpdates() = runBlocking {
        val scope = liveIoTestScope()
        try {
            val controller = VoiceController(
                http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
                scope = scope,
                capabilities = { emptyMap() },
            )
            assertFalse(controller.startMicCheck())
            assertEquals(LocalMicMeterState.IDLE, controller.localMicMeter.value)

            val engine = FakeMeterVoiceEngine()
            var currentSettings = VoiceProcessingSettings(micGain = 1.4f)
            controller.voiceProcessingSettings = { currentSettings }
            controller.engine = engine

            assertTrue(controller.startMicCheck())
            assertEquals(1, engine.startMicCheckCalls)
            assertEquals(1.4f, engine.appliedSettings.last().micGain, 0.001f)
            val _ = controller.localMicMeter.awaitState { it.tuningActive && it.level > 0.4f }

            // Updating gain while idle during Mic Check forwards directly to the engine.
            currentSettings = currentSettings.copy(micGain = 0.7f)
            controller.applyVoiceProcessing(currentSettings)
            assertEquals(0.7f, engine.appliedSettings.last().micGain, 0.001f)

            // Live clipping updates propagate through controller.localMicMeter.
            engine.meterFlow.value = LocalMicMeterState(
                level = 0.92f,
                clipping = true,
                tuningActive = true,
                capturing = true,
            )
            val _ = controller.localMicMeter.awaitState { it.clipping && it.level >= 0.9f }

            controller.stopMicCheck()
            assertEquals(1, engine.stopMicCheckCalls)
            val _ = controller.localMicMeter.awaitState { !it.tuningActive && it.level == 0f }
        } finally {
            scope.cancel()
        }
    }
}
