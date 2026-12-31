package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.resolveParcelAudioBarCornerRadius
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Verifies that `Modifier.macAquaPorcelainSurface` paints its base fill (when configured) and
 * porcelain sheen **before** `drawContent()` so child content is never veiled by translucent
 * crown highlights, and verifies outer-surface porcelain wiring on [ParcelAudioBarContent] and
 * [LoginCardShell].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MacAquaPorcelainDrawOrderComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val bounds = node.boundsInRoot
        val fullBitmap = createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        rootView.draw(Canvas(fullBitmap))
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private fun collectPorcelainModifierStrings(node: SemanticsNode): List<String> {
        val matches = mutableListOf<String>()
        fun visit(current: SemanticsNode) {
            current.layoutInfo.getModifierInfo().forEach { info ->
                val text = info.modifier.toString()
                if (text.contains("ThemedMacAquaPorcelainSurfaceElement")) {
                    matches += text
                }
            }
            current.children.forEach(::visit)
        }
        visit(node)
        return matches
    }

    @Test
    fun porcelainPaintsBaseFillAndSheenBehindChildContentWithoutVeiling() {
        var rootView: View? = null
        val baseColor = Color(0xFF28466E)
        val childColor = Color(0xFF0A1420)
        val palette = Palettes.byKey("aqua_pinstripe")

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                Box(
                    modifier = Modifier
                        .size(width = 96.dp, height = 64.dp)
                        .macAquaPorcelainSurface(
                            cornerRadius = 0.dp,
                            containerColor = baseColor,
                            paintContainerFill = true,
                        )
                        .testTag("porcelain_draw_order_host"),
                ) {
                    // Child placed in the upper crown zone (top 36%) where overdraw previously veiled content
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(width = 32.dp, height = 20.dp)
                            .background(childColor),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val bitmap = captureNodeBitmap(requireNotNull(rootView), "porcelain_draw_order_host")
        // Uncovered top-left pixel (x=4, y=2) must show baseColor + porcelain crown highlight (brighter than baseColor)
        val crownPixel = Color(bitmap.getPixel(4, 2))
        assertNotEquals(
            "Uncovered top crown area must paint porcelain fill + highlight, not transparent",
            Color.Transparent.toArgb(),
            crownPixel.toArgb(),
        )
        assertTrue(
            "Uncovered top crown pixel must be brighter than baseColor due to porcelain sheen (crown=$crownPixel, base=$baseColor)",
            crownPixel.red > baseColor.red || crownPixel.green > baseColor.green || crownPixel.blue > baseColor.blue,
        )

        // Child pixel in top-right (inside the upper crown region) must remain exact childColor with zero veiling
        val childPixel = Color(bitmap.getPixel(bitmap.width - 8, 4))
        assertTrue(
            "Child pixel in top crown zone must not be veiled by porcelain highlight (expected=$childColor, actual=$childPixel)",
            abs(childPixel.red - childColor.red) < 0.02f &&
                abs(childPixel.green - childColor.green) < 0.02f &&
                abs(childPixel.blue - childColor.blue) < 0.02f,
        )
    }

    @Test
    fun porcelainHighContrastPaintsOpaqueBaseFillWithoutSheen() {
        var rootView: View? = null
        val translucentBase = Color(0xCC28466E)
        val expectedOpaque = translucentBase.copy(alpha = 1f)
        val palette = Palettes.byKey("aqua_pinstripe")

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA, highContrastOverride = true) {
                CompositionLocalProvider(LocalHighContrastEnabled provides true) {
                    Box(
                        modifier = Modifier
                            .size(width = 80.dp, height = 48.dp)
                            .macAquaPorcelainSurface(
                                cornerRadius = 0.dp,
                                containerColor = translucentBase,
                                paintContainerFill = true,
                            )
                            .testTag("porcelain_hc_host"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val bitmap = captureNodeBitmap(requireNotNull(rootView), "porcelain_hc_host")
        val topPixel = Color(bitmap.getPixel(bitmap.width / 2, 2))
        assertTrue(
            "High-contrast porcelain must paint opaque base fill without sheen (expected=$expectedOpaque, actual=$topPixel)",
            abs(topPixel.red - expectedOpaque.red) < 0.02f &&
                abs(topPixel.green - expectedOpaque.green) < 0.02f &&
                abs(topPixel.blue - expectedOpaque.blue) < 0.02f &&
                topPixel.alpha >= 0.99f,
        )
    }

    @Test
    fun parcelAudioBarFloatingOverlayAndLoginCardShellWirePorcelainFillAndGeometry() {
        val palette = Palettes.byKey("aqua_pinstripe")
        val audioState = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Aqua Stream", station = "Porcelain FM"),
        )
        val audioSettings = AudioSettings(musicOn = true, musicVolume = 0.5f)
        var capturedCardSurface = Color.Unspecified
        var expectedBarCornerRadius = 0.dp

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.MAC_AQUA) {
                val layout = LocalLinkpointLayout.current
                val look = LocalLinkpointLook.current
                capturedCardSurface = look.cardSurface.copy(alpha = 1f)
                expectedBarCornerRadius = resolveParcelAudioBarCornerRadius(
                    floatingOverlay = true,
                    layout = layout,
                )
                Box(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    ParcelAudioBarContent(
                        audioState = audioState,
                        audioSettings = audioSettings,
                        compact = false,
                        floatingOverlay = true,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                    )
                }
                Box(modifier = Modifier.fillMaxWidth().testTag("login_card_shell_host")) {
                    LoginCardShell(
                        layout = layout,
                        look = look,
                        glassEnabled = true,
                    ) {
                        Text("Login Form")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val barPorcelain = collectPorcelainModifierStrings(
            composeRule.onNodeWithTag("parcel_audio_bar", useUnmergedTree = true).fetchSemanticsNode(),
        )
        assertEquals("Expected single porcelain modifier on ParcelAudioBar", 1, barPorcelain.size)
        assertTrue(
            "Floating ParcelAudioBar must pass resolved barCornerRadius ($expectedBarCornerRadius) and paintContainerFill=true, got ${barPorcelain.single()}",
            barPorcelain.single().contains("cornerRadius=$expectedBarCornerRadius") &&
                barPorcelain.single().contains("paintContainerFill=true"),
        )

        val loginPorcelain = collectPorcelainModifierStrings(
            composeRule.onNodeWithTag("login_card_shell_host", useUnmergedTree = true).fetchSemanticsNode(),
        )
        assertEquals("Expected single porcelain modifier on LoginCardShell", 1, loginPorcelain.size)
        assertTrue(
            "LoginCardShell must pass look.cardSurface.copy(alpha = 1f) and paintContainerFill=true, got ${loginPorcelain.single()}",
            loginPorcelain.single().contains("containerColor=$capturedCardSurface") &&
                loginPorcelain.single().contains("paintContainerFill=true"),
        )
    }
}
