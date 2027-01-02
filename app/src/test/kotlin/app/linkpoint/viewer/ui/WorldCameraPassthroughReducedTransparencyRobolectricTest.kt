package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughBackend
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * Compose Robolectric test verifying that [WorldCameraPassthroughOverlay] renders opaque (`1.0f`
 * alpha) top/bottom scrims and glass pills with zero backdrop bleed-through when
 * `glassEffectsEnabled = false`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldCameraPassthroughReducedTransparencyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldCameraPassthroughOverlayRendersOpaqueScrimsWhenGlassEffectsDisabled() {
        val anchoredState = CameraPassthroughState(
            requested = true,
            active = true,
            lens = CameraPassthroughLens.REAR,
            backend = CameraPassthroughBackend.ARCORE_6DOF,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreTrackingStatus = ArCoreTrackingStatus.ANCHORED,
            liveLightMatchEnabled = false,
        )
        var hostView: View? = null
        var resolvedScrimColors: ViewportOverlayScrimColors? = null

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.DEFAULT,
                glassEffectsEnabled = false,
            ) {
                resolvedScrimColors = rememberViewportOverlayScrimColors()
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(360.dp)
                            .background(Color.Black)
                            .testTag("passthrough_black"),
                    ) {
                        WorldCameraPassthroughOverlay(
                            state = anchoredState,
                            notice = null,
                            captureMode = PhototoolsCaptureMode.PHOTO,
                            videoRecordingSupported = true,
                            isVideoRecording = false,
                            isCapturingPhoto = false,
                            onExitPassthrough = {},
                            onResetAnchor = {},
                            onRecenter = {},
                            onToggleLiveLightMatch = {},
                            onToggleLens = {},
                            onOpenPhototools = {},
                            onSelectCaptureMode = {},
                            onShutterClick = {},
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(360.dp)
                            .background(Color.White)
                            .testTag("passthrough_white"),
                    ) {
                        WorldCameraPassthroughOverlay(
                            state = anchoredState,
                            notice = null,
                            captureMode = PhototoolsCaptureMode.PHOTO,
                            videoRecordingSupported = true,
                            isVideoRecording = false,
                            isCapturingPhoto = false,
                            onExitPassthrough = {},
                            onResetAnchor = {},
                            onRecenter = {},
                            onToggleLiveLightMatch = {},
                            onToggleLens = {},
                            onOpenPhototools = {},
                            onSelectCaptureMode = {},
                            onShutterClick = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val scrims = requireNotNull(resolvedScrimColors)
        assertEquals(1.0f, scrims.topScrimStrong.alpha, 0.0001f)
        assertEquals(1.0f, scrims.topScrimControl.alpha, 0.0001f)
        assertEquals(1.0f, scrims.bottomScrimControl.alpha, 0.0001f)
        assertEquals(1.0f, scrims.bottomScrimStrong.alpha, 0.0001f)
        assertEquals(1.0f, scrims.glassPillContainer.alpha, 0.0001f)

        val view = requireNotNull(hostView)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val blackBounds = composeRule.onNodeWithTag("passthrough_black").fetchSemanticsNode().boundsInRoot
        val whiteBounds = composeRule.onNodeWithTag("passthrough_white").fetchSemanticsNode().boundsInRoot
        // Sample the top scrim band (top-center, 2px from top) and bottom scrim band (bottom-center, 2px from bottom)
        val sampleX = ((blackBounds.left + blackBounds.right) * 0.5f).roundToInt()
        val topOffset = 2
        val bottomOffset = 2
        val blackTopPixel = bitmap.getPixel(sampleX, (blackBounds.top + topOffset).roundToInt())
        val whiteTopPixel = bitmap.getPixel(sampleX, (whiteBounds.top + topOffset).roundToInt())
        assertEquals(
            "WorldCameraPassthroughOverlay top scrim must be opaque over black and white backdrops when glassEffectsEnabled=false",
            blackTopPixel,
            whiteTopPixel,
        )
        val blackBottomPixel = bitmap.getPixel(sampleX, (blackBounds.bottom - bottomOffset).roundToInt())
        val whiteBottomPixel = bitmap.getPixel(sampleX, (whiteBounds.bottom - bottomOffset).roundToInt())
        assertEquals(
            "WorldCameraPassthroughOverlay bottom scrim must be opaque over black and white backdrops when glassEffectsEnabled=false",
            blackBottomPixel,
            whiteBottomPixel,
        )
    }
}
