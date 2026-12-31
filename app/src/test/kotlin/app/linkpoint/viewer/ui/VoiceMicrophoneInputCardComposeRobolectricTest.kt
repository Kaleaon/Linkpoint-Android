package app.linkpoint.viewer.ui

import android.Manifest
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.IceServerConfig
import app.linkpoint.core.voice.LocalMicMeterState
import app.linkpoint.core.voice.VoiceEngine
import app.linkpoint.core.voice.VoicePeerConnection
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.loadVoiceProcessingSettings
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.SegmentedMeterTone
import app.linkpoint.viewer.ui.components.resolveSegmentedMeterState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class VoiceMicrophoneInputCardComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeMeterEngine : VoiceEngine {
        val meter = MutableStateFlow(LocalMicMeterState.IDLE)
        override val localMicMeter: StateFlow<LocalMicMeterState> = meter
        val appliedSettings = mutableListOf<VoiceProcessingSettings>()
        var startCalls: Int = 0
        var stopCalls: Int = 0

        override fun createPeerConnection(iceServers: List<IceServerConfig>): VoicePeerConnection = throw UnsupportedOperationException("Not needed in UI test")

        override fun applyVoiceProcessing(settings: VoiceProcessingSettings) {
            appliedSettings += settings
        }

        override fun startMicCheck(): Boolean {
            startCalls++
            meter.value = LocalMicMeterState(
                level = 0.55f,
                clipping = false,
                tuningActive = true,
                capturing = true,
            )
            return true
        }

        override fun stopMicCheck() {
            stopCalls++
            meter.value = LocalMicMeterState.IDLE
        }
    }

    @Test
    fun voiceControlsSheetRendersMicInputCardTouchTargetsSemanticsAndAutoStopsOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val fakeEngine = FakeMeterEngine()
        app.host.session.voice.engine = fakeEngine
        app.host.updateVoiceProcessingSettings(
            VoiceProcessingSettings(
                echoCancellation = true,
                automaticGainControl = true,
                noiseSuppressionLevel = VoiceProcessingSettings.NS_VERY_HIGH,
                micGain = 1.0f,
            ),
        )

        var showSheet by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    VoiceControlsSheet(host = app.host, onClose = { showSheet = false })
                }
            }
        }
        composeRule.waitForIdle()

        // Mic Check toggle meets 48dp minimum touch target and toggles tuning mode.
        val toggle = composeRule.onNodeWithTag("voice_mic_check_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val _ = toggle.assertTextContains("Start Mic Check")
        val _ = toggle.performClick()
        composeRule.waitForIdle()
        assertEquals(1, fakeEngine.startCalls)
        val _ = composeRule.onNodeWithTag("voice_mic_check_toggle").assertTextContains("Stop Mic Check")

        // Five-segment SegmentedMeter exposes stepped ProgressBarRangeInfo and TalkBack semantics.
        val activeMeter = composeRule.onNodeWithTag("voice_mic_level_meter")
            .performScrollTo()
            .assertIsDisplayed()
            .assertRangeInfoEquals(
                ProgressBarRangeInfo(
                    current = 3f,
                    range = 0f..MIC_METER_SEGMENT_COUNT.toFloat(),
                    steps = MIC_METER_SEGMENT_COUNT,
                ),
            )
        val activeNode = activeMeter.fetchSemanticsNode()
        assertFalse(
            "Expected non-empty contentDescription on live mic meter",
            activeNode.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty(),
        )
        val nominalResolved = resolveSegmentedMeterState(
            value = 3f,
            min = 0f,
            max = MIC_METER_SEGMENT_COUNT.toFloat(),
            segments = MIC_METER_SEGMENT_COUNT,
            isLive = true,
            higherIsBetter = false,
            criticalThreshold = (OVERDRIVEN_FIRST_SEGMENT_INDEX + 1).toFloat(),
        )
        assertEquals(3, nominalResolved.filledSegments)
        assertEquals(SegmentedMeterTone.NOMINAL, nominalResolved.tone)

        fakeEngine.meter.value = LocalMicMeterState(
            level = 0.92f,
            clipping = true,
            tuningActive = true,
            capturing = true,
        )
        composeRule.waitUntil(timeoutMillis = 2_000L) {
            app.host.session.voice.localMicMeter.value.clipping
        }
        composeRule.waitForIdle()
        val clippingMeter = composeRule.onNodeWithTag("voice_mic_level_meter")
            .assertRangeInfoEquals(
                ProgressBarRangeInfo(
                    current = 5f,
                    range = 0f..MIC_METER_SEGMENT_COUNT.toFloat(),
                    steps = MIC_METER_SEGMENT_COUNT,
                ),
            )
        val meterNode = clippingMeter.fetchSemanticsNode()
        val stateDesc = meterNode.config.getOrNull(SemanticsProperties.StateDescription)
        assertNotNull("Expected TalkBack stateDescription on live mic meter", stateDesc)
        assertTrue("Expected clipping in meter stateDescription, got: $stateDesc", stateDesc!!.contains("Clipping", ignoreCase = true))
        val clippingResolved = resolveSegmentedMeterState(
            value = 5f,
            min = 0f,
            max = MIC_METER_SEGMENT_COUNT.toFloat(),
            segments = MIC_METER_SEGMENT_COUNT,
            isLive = true,
            higherIsBetter = false,
            criticalThreshold = (OVERDRIVEN_FIRST_SEGMENT_INDEX + 1).toFloat(),
        )
        assertEquals(5, clippingResolved.filledSegments)
        assertEquals(SegmentedMeterTone.CRITICAL, clippingResolved.tone)

        // AGC helper note is visible when AGC is enabled.
        val _ = composeRule.onNodeWithTag("voice_mic_agc_helper_note")
            .performScrollTo()
            .assertIsDisplayed()

        // Dragging / setting gain slider to 1.40f (140%) updates session, engine, and Prefs.
        val _ = composeRule.onNodeWithTag("voice_mic_gain_slider")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(1.40f)) }
        composeRule.waitForIdle()
        assertEquals(1.40f, app.host.session.voiceProcessingSettings.value.micGain, 0.05f)
        assertEquals(1.40f, app.host.prefs.loadVoiceProcessingSettings().micGain, 0.05f)
        assertEquals(1.40f, fakeEngine.appliedSettings.last().micGain, 0.05f)

        // Dismissing the sheet automatically calls stopMicCheck().
        showSheet = false
        composeRule.waitForIdle()
        assertTrue("Expected stopMicCheck() on sheet dismissal", fakeEngine.stopCalls >= 1)
    }

    @Test
    fun audioAndVoiceSettingsSyncsMicGainAndShowsPermissionHintWhenDenied() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val fakeEngine = FakeMeterEngine()
        app.host.session.voice.engine = fakeEngine
        app.host.updateVoiceProcessingSettings(
            VoiceProcessingSettings(
                automaticGainControl = false,
                micGain = 0.70f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AudioAndVoiceSettingsPanel(
                        host = app.host,
                        presetGroup = PaletteFamily.entries.first(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Permission hint is shown and meter stays flat with stepped range info when RECORD_AUDIO is denied.
        val _ = composeRule.onNodeWithTag("voice_mic_level_meter")
            .performScrollTo()
            .assertIsDisplayed()
            .assertRangeInfoEquals(
                ProgressBarRangeInfo(
                    current = 0f,
                    range = 0f..MIC_METER_SEGMENT_COUNT.toFloat(),
                    steps = MIC_METER_SEGMENT_COUNT,
                ),
            )
        val _ = composeRule.onNodeWithTag("voice_mic_meter_caption")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("permission", substring = true, ignoreCase = true)
        assertEquals(0, rememberMicMeterSegments(LocalMicMeterState(level = 0.9f, clipping = true, tuningActive = true, capturing = true), hasMicPermission = false))

        // Adjusting gain in Settings updates host & Prefs immediately.
        val _ = composeRule.onNodeWithTag("voice_mic_gain_slider")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(1.25f)) }
        composeRule.waitForIdle()
        assertEquals(1.25f, app.host.session.voiceProcessingSettings.value.micGain, 0.05f)
        assertEquals(1.25f, app.host.prefs.loadVoiceProcessingSettings().micGain, 0.05f)
        assertFalse(app.host.session.voiceProcessingSettings.value.automaticGainControl)
    }
}
