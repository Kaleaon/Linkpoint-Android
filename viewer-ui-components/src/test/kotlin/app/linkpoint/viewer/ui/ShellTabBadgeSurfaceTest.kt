package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShellTabBadgeSurfaceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun glossyPackBadgeRendersCalibratedOpaqueColorRatherThanCardGloss() {
        lateinit var rootView: View
        var expected = Color.Unspecified
        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    val cs = MaterialTheme.colorScheme
                    expected = resolveShellTabBadgeColors(
                        colorScheme = cs,
                        active = true,
                        activeTabContainerColor = cs.primaryContainer,
                    ).container
                    Box(Modifier.size(120.dp, 64.dp)) {
                        ShellTabBadge(
                            count = 1,
                            destination = NavDestination.CHAT,
                            modifier = Modifier.size(80.dp, 48.dp),
                            active = true,
                            activeTabContainerColor = cs.primaryContainer,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val bitmap = createBitmap(width = rootView.width, height = rootView.height, config = Bitmap.Config.ARGB_8888)
        composeRule.runOnIdle {
            rootView.draw(Canvas(bitmap))
        }
        // Two interior samples well outside the centered single-digit glyph and decorative rim.
        val x = (bounds.left + bounds.width * 0.25f).roundToInt()
        for (fraction in listOf(0.30f, 0.70f)) {
            val y = (bounds.top + bounds.height * fraction).roundToInt()
            assertEquals("Badge interior must be the calibrated opaque color", expected.toArgb(), bitmap.getPixel(x, y))
        }
    }
}
