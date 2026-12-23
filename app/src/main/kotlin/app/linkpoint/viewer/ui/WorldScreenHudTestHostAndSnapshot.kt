package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.ColorSpace
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldSurfaceView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * Testable HUD and chrome host for [WorldScreen] that bypasses native Filament/GLES engine
 * probing and mounts [WorldScreenActiveContent] directly with an injected [WorldRenderEngine]
 * (such as `FakeWorldRenderEngine` under Robolectric).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorldScreenHudTestHost(
    host: ViewerHost,
    selection: Pair<WorldRenderEngine, RenderBackendStatus>,
    isActive: Boolean = true,
    zenMode: Boolean = false,
    onToggleZen: () -> Unit = {},
    onFocusChat: () -> Unit = {},
    onOpenGraphicsSettings: () -> Unit = {},
    onOpenHudLayoutSettings: () -> Unit = {},
    onOpenMoreDestination: (String) -> Unit = {},
    onOpenWorldMap: () -> Unit = {},
    isSplitCockpitDocked: Boolean = false,
    onOpenDockedPane: ((SplitCockpitPane) -> Unit)? = null,
    onFirstViewportFrameReady: () -> Unit = {},
    desktopCameraHudVisible: Boolean? = null,
    onToggleDesktopCameraHud: (() -> Unit)? = null,
    onDismissDesktopCameraHud: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current.applicationContext
    val focusManager = LocalFocusManager.current
    val hostWindowView = LocalView.current
    val scope = rememberCoroutineScope()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val renderEngineBackend by host.renderEngineBackend.collectAsStateWithLifecycle()
    val filamentGraphicsApi by host.filamentGraphicsApi.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val engineHolder = remember(selection.first) { arrayOf<WorldRenderEngine?>(selection.first) }
    val composedRendererHolder = remember(selection.first) { arrayOf<WorldRenderEngine?>(selection.first) }
    val isActiveFlow = remember { MutableStateFlow(isActive) }
    val persistedDesktopCameraHudVisible by host.desktopCameraHudVisible.collectAsStateWithLifecycle()
    val effectiveDesktopCameraHudVisible = desktopCameraHudVisible ?: persistedDesktopCameraHudVisible
    val effectiveToggleDesktopCameraHud = onToggleDesktopCameraHud ?: host::toggleDesktopCameraHudVisible
    val effectiveDismissDesktopCameraHud = onDismissDesktopCameraHud ?: {
        host.setDesktopCameraHudVisible(false)
    }
    SideEffect {
        isActiveFlow.value = isActive
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("world_screen_hud_root"),
    ) {
        WorldScreenActiveContent(
            host = host,
            selection = selection,
            engineHolder = engineHolder,
            composedRendererHolder = composedRendererHolder,
            ctx = ctx,
            focusManager = focusManager,
            hostWindowView = hostWindowView,
            scope = scope,
            isActiveFlow = isActiveFlow,
            audioSettings = audioSettings,
            renderEngineBackend = renderEngineBackend,
            filamentGraphicsApi = filamentGraphicsApi,
            renderBackendStatus = renderBackendStatus,
            isActive = isActive,
            zenMode = zenMode,
            onToggleZen = onToggleZen,
            onFocusChat = onFocusChat,
            onOpenGraphicsSettings = onOpenGraphicsSettings,
            onOpenHudLayoutSettings = onOpenHudLayoutSettings,
            onOpenMoreDestination = onOpenMoreDestination,
            onOpenWorldMap = onOpenWorldMap,
            isSplitCockpitDocked = isSplitCockpitDocked,
            onOpenDockedPane = onOpenDockedPane,
            onFirstViewportFrameReady = onFirstViewportFrameReady,
            desktopCameraHudVisible = effectiveDesktopCameraHudVisible,
            onToggleDesktopCameraHud = effectiveToggleDesktopCameraHud,
            onDismissDesktopCameraHud = effectiveDismissDesktopCameraHud,
        )
    }
}

internal const val STEP_NUDGE_MS = 350L
internal const val STEP_TURN_RAD = 0.28f
internal const val KEY_TAP_PULSE_MS = 160L
internal const val KEY_TAP_TURN_RAD = 0.08f
internal const val HUD_LOUPE_MAX_DIMENSION_CONSTRAINED_PX = 720
internal const val HUD_LOUPE_MAX_DIMENSION_STANDARD_PX = 1080
internal const val HUD_LOUPE_MAX_DIMENSION_HIGH_END_PX = 1440

/**
 * Returns the maximum pixel dimension (longest edge) for HUD precision loupe viewport captures
 * based on the device's [DeviceTier], capping transient ARGB_8888 allocation size while
 * preserving crisp 4x crop fidelity.
 */
internal fun hudLoupeCaptureMaxDimensionPx(deviceTier: DeviceTier): Int = when (deviceTier) {
    DeviceTier.CONSTRAINED -> HUD_LOUPE_MAX_DIMENSION_CONSTRAINED_PX
    DeviceTier.STANDARD -> HUD_LOUPE_MAX_DIMENSION_STANDARD_PX
    DeviceTier.HIGH_END -> HUD_LOUPE_MAX_DIMENSION_HIGH_END_PX
}

@OptIn(ExperimentalMaterial3Api::class)
internal suspend fun captureViewportSnapshotBitmap(
    sv: WorldSurfaceView,
    renderer: WorldRenderEngine,
    requestHdr: Boolean,
    batterySaver: Boolean,
    passthroughCameraBackgroundProvider: (suspend () -> Bitmap?)? = null,
    thermalProtectionActive: Boolean = false,
    maxDimensionPx: Int = 0,
): Bitmap? {
    val preferredColorSpace = if (renderer.isDisplayP3OutputActive) {
        ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    } else {
        null
    }
    val bmp = if (passthroughCameraBackgroundProvider != null) {
        SnapshotCapture.capturePassthroughCompositeBitmap(
            surfaceView = sv,
            cameraBackgroundProvider = passthroughCameraBackgroundProvider,
            preferredColorSpace = preferredColorSpace,
        )
    } else {
        SnapshotCapture.captureSurfaceBitmap(
            surfaceView = sv,
            preferredColorSpace = preferredColorSpace,
            maxDimensionPx = maxDimensionPx,
        )
    } ?: return null
    if (requestHdr && renderer.isHdrSnapshotEligible(batterySaver, thermalProtectionActive)) {
        val hdrFrame = renderer.captureHdrLinearFrame()
        if (hdrFrame != null) {
            val _ = withContext(Dispatchers.Default) {
                SnapshotCapture.attachUltraHdrGainmap(bmp, hdrFrame)
            }
        }
    }
    return bmp
}
