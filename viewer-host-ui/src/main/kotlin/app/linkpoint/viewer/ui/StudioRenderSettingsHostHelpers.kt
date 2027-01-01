package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.StudioRenderSettings
import app.linkpoint.viewer.world.VSyncMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

val ViewerHost.buildStudioTrimEvent: StateFlow<ViewerHost.MemoryTrimEvent>
    get() = dressingRoomTrimEvent

fun initialStudioRenderSettings(host: ViewerHost?): StudioRenderSettings = if (host == null) {
    StudioRenderSettings()
} else {
    StudioRenderSettings(
        batterySaverEnabled = host.batterySaverEnabled.value,
        frameRateCap = host.frameRateCap.value,
        vsyncMode = host.vsyncMode.value,
    )
}

@Composable
fun rememberHostStudioRenderSettings(host: ViewerHost?): StudioRenderSettings {
    val fallbackBatterySaverFlow = remember { MutableStateFlow(false) }
    val fallbackFrameRateCapFlow = remember { MutableStateFlow(FrameRateCap.AUTO) }
    val fallbackVsyncModeFlow = remember { MutableStateFlow(VSyncMode.ADAPTIVE) }
    val batterySaverFlow = host?.batterySaverEnabled ?: fallbackBatterySaverFlow
    val frameRateCapFlow = host?.frameRateCap ?: fallbackFrameRateCapFlow
    val vsyncModeFlow = host?.vsyncMode ?: fallbackVsyncModeFlow
    val batterySaverEnabled by batterySaverFlow.collectAsStateWithLifecycle()
    val frameRateCap by frameRateCapFlow.collectAsStateWithLifecycle()
    val vsyncMode by vsyncModeFlow.collectAsStateWithLifecycle()
    return remember(batterySaverEnabled, frameRateCap, vsyncMode) {
        StudioRenderSettings(
            batterySaverEnabled = batterySaverEnabled,
            frameRateCap = frameRateCap,
            vsyncMode = vsyncMode,
        )
    }
}
