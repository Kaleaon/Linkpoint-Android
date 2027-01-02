package app.linkpoint.viewer.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Compose Robolectric test verifying that [HudAdjustModeBanner] renders an opaque (`1.0f` alpha)
 * fill with zero backdrop bleed-through when `glassEffectsEnabled = false`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HudAdjustModeBannerReducedTransparencyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_world_adjusting
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun hudAdjustModeBannerRendersOpaqueFillWhenGlassEffectsDisabled() {
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.DEFAULT,
                glassEffectsEnabled = false,
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .background(Color.Black)
                            .padding(8.dp)
                            .testTag("banner_host_black"),
                    ) {
                        HudAdjustModeBanner(
                            activeHudLabel = "Radar",
                            hudScalePercent = 100,
                            onReset = {},
                            onDone = {},
                        )
                    }
                    Box(
                        modifier = Modifier
                            .background(Color.White)
                            .padding(8.dp)
                            .testTag("banner_host_white"),
                    ) {
                        HudAdjustModeBanner(
                            activeHudLabel = "Radar",
                            hudScalePercent = 100,
                            onReset = {},
                            onDone = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val blackBounds = composeRule.onNodeWithTag("banner_host_black").fetchSemanticsNode().boundsInRoot
        val whiteBounds = composeRule.onNodeWithTag("banner_host_white").fetchSemanticsNode().boundsInRoot
        // Sample inside the banner padding inset (top-left interior of the banner card)
        // where only the banner fill (not text/buttons) is painted.
        val insetX = 14
        val insetY = 14
        val blackPixel = bitmap.getPixel(
            (blackBounds.left + insetX).roundToInt(),
            (blackBounds.top + insetY).roundToInt(),
        )
        val whitePixel = bitmap.getPixel(
            (whiteBounds.left + insetX).roundToInt(),
            (whiteBounds.top + insetY).roundToInt(),
        )
        assertEquals(
            "HudAdjustModeBanner must render identical opaque pixels over black and white backdrops when glassEffectsEnabled=false",
            blackPixel,
            whitePixel,
        )
    }
}
