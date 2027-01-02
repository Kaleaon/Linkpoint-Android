package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * Compose Robolectric test verifying that [ThemedViewportOverlay] renders opaque (`1.0f` alpha)
 * fills with zero backdrop bleed-through when `glassEffectsEnabled = false` across STANDARD,
 * BEVEL, FROSTED, GLOSS, and AQUA_PORCELAIN layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedViewportOverlayReducedTransparencyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedViewportOverlayRendersOpaqueFillWhenGlassEffectsDisabledAcrossAllTreatments() {
        val packs = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.WIN95,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
        )
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            Column {
                for (pack in packs) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first { !it.light },
                        layout = pack,
                        glassEffectsEnabled = false,
                    ) {
                        Box(
                            modifier = Modifier
                                .background(Color.Black)
                                .padding(4.dp),
                        ) {
                            ThemedViewportOverlay(
                                modifier = Modifier
                                    .size(96.dp, 36.dp)
                                    .testTag("overlay_black_${pack.key}"),
                            ) {
                                Text(text = "")
                            }
                        }
                        Box(
                            modifier = Modifier
                                .background(Color.White)
                                .padding(4.dp),
                        ) {
                            ThemedViewportOverlay(
                                modifier = Modifier
                                    .size(96.dp, 36.dp)
                                    .testTag("overlay_white_${pack.key}"),
                            ) {
                                Text(text = "")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        for (pack in packs) {
            val blackBounds = composeRule.onNodeWithTag("overlay_black_${pack.key}").fetchSemanticsNode().boundsInRoot
            val whiteBounds = composeRule.onNodeWithTag("overlay_white_${pack.key}").fetchSemanticsNode().boundsInRoot
            val blackCenterPixel = bitmap.getPixel(
                ((blackBounds.left + blackBounds.right) * 0.5f).roundToInt(),
                ((blackBounds.top + blackBounds.bottom) * 0.5f).roundToInt(),
            )
            val whiteCenterPixel = bitmap.getPixel(
                ((whiteBounds.left + whiteBounds.right) * 0.5f).roundToInt(),
                ((whiteBounds.top + whiteBounds.bottom) * 0.5f).roundToInt(),
            )
            assertEquals(
                "${pack.key} ThemedViewportOverlay must render identically over black and white backdrops when glassEffectsEnabled=false",
                blackCenterPixel,
                whiteCenterPixel,
            )
        }
    }
}
