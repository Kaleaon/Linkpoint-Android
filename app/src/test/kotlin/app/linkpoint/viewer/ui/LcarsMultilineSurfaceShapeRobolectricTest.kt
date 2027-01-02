package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * Unit and native-graphics Robolectric regression tests verifying that [Composer] and
 * [McpCodeBlockSurface] route to bounded 12.dp trailing corners (`multilineInputShape`) in LCARS
 * while keeping [androidx.compose.ui.graphics.RectangleShape] for Pip-Boy's [Composer] and
 * standard `inputShape` for all non-LCARS layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LcarsMultilineSurfaceShapeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun resolveLook(pack: LayoutPack) = run {
        val palette = Palettes.byKey("lcars_tng")
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        LookResolver.resolve(pack, scheme, extra)
    }

    @Test
    fun resolveMcpCodeBlockShapeUsesMultilineInputShapeInLcarsAndInputShapeInNonLcarsPacks() {
        val lcarsLook = resolveLook(LayoutPacks.LCARS)
        val lcarsShape = resolveMcpCodeBlockShape(lcarsLook)
        assertEquals(LcarsChromeTokens.Default.multilineInputShape, lcarsShape)
        assertNotEquals(LcarsChromeTokens.Default.inputShape, lcarsShape)

        for (pack in LayoutPacks.ALL.filter { it.look.card != CardStyle.CAP }) {
            val look = resolveLook(pack)
            assertEquals(
                "${pack.key} McpCodeBlockSurface shape must stay inputShape",
                look.inputShape,
                resolveMcpCodeBlockShape(look),
            )
        }
    }

    @Test
    fun lcarsChatComposerAndMcpCodeBlockRenderBoundedTrailingCorners() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lcarsPalette = Palettes.byKey("lcars_tng")
        val backdropColor = Color(0xFF1A2433)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(palette = lcarsPalette, layout = LayoutPacks.LCARS) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(backdropColor)
                            .padding(8.dp),
                    ) {
                        Composer(
                            host = app.host,
                            text = "LCARS multiline chat line 1\nline 2 with right edge text\nline 3",
                            onText = {},
                            hint = "Say something...",
                            dictationKey = ChatDraftKey.Local,
                            isLocalChat = true,
                            onSend = {},
                        )
                        McpCodeBlockSurface(
                            modifier = Modifier.testTag("lcars_mcp_code_block"),
                        ) {
                            Text(
                                text = "https://relay.example.invalid/mcp/v1/session/0123456789abcdef\n" +
                                    "SHA-256: AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99\n" +
                                    "token_9876543210fedcba9876543210fedcba",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                ),
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bgArgb = backdropColor.toArgbInt()

        val composerBitmap = captureNodeBitmap(rootView, "chat_composer_input")
        assertTrue("LCARS ChatComposer input must be tall enough for multiline layout", composerBitmap.height >= 72)
        val composerInsideAt14 = composerBitmap.getPixel(composerBitmap.width - 1 - 14, 2) != bgArgb
        val composerRightEdgeAtY14 = (composerBitmap.width - 3 until composerBitmap.width).any { x ->
            composerBitmap.getPixel(x, 14) != bgArgb
        }
        assertTrue(
            "LCARS ChatComposer must NOT clip top edge at x=w-15 (bounded 12dp trailing corner)",
            composerInsideAt14,
        )
        assertTrue(
            "LCARS ChatComposer must reach right border by y=14px (bounded 12dp trailing corner)",
            composerRightEdgeAtY14,
        )

        val codeBlockBitmap = captureNodeBitmap(rootView, "lcars_mcp_code_block")
        assertTrue("LCARS McpCodeBlockSurface must be tall enough for multiline text", codeBlockBitmap.height >= 64)
        val codeBlockInsideAt14 = codeBlockBitmap.getPixel(codeBlockBitmap.width - 1 - 14, 2) != bgArgb
        val codeBlockRightEdgeAtY14 = (codeBlockBitmap.width - 3 until codeBlockBitmap.width).any { x ->
            codeBlockBitmap.getPixel(x, 14) != bgArgb
        }
        assertTrue(
            "LCARS McpCodeBlockSurface must NOT clip top edge at x=w-15 (bounded 12dp trailing corner)",
            codeBlockInsideAt14,
        )
        assertTrue(
            "LCARS McpCodeBlockSurface must reach right border by y=14px (bounded 12dp trailing corner)",
            codeBlockRightEdgeAtY14,
        )
    }

    @Test
    fun pipBoyChatComposerPreservesSharpRectangleShape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val backdropColor = Color(0xFF1A2433)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(backdropColor)
                            .padding(8.dp),
                    ) {
                        Composer(
                            host = app.host,
                            text = "PIP-BOY multiline\nline 2",
                            onText = {},
                            hint = "Say something...",
                            dictationKey = ChatDraftKey.Local,
                            isLocalChat = true,
                            onSend = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bgArgb = backdropColor.toArgbInt()
        val pipBoyBitmap = captureNodeBitmap(rootView, "chat_composer_input")
        assertTrue("Pip-Boy ChatComposer input must be rendered", pipBoyBitmap.width >= 48 && pipBoyBitmap.height >= 48)
        val sharpTopRight = (pipBoyBitmap.width - 3 until pipBoyBitmap.width).any { x ->
            (0..2).any { y -> pipBoyBitmap.getPixel(x, y) != bgArgb }
        }
        assertTrue(
            "Pip-Boy ChatComposer must preserve sharp RectangleShape at top-right corner",
            sharpTopRight,
        )
    }

    private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
        (alpha * 255f).roundToInt(),
        (red * 255f).roundToInt(),
        (green * 255f).roundToInt(),
        (blue * 255f).roundToInt(),
    )

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val right = bounds.right.roundToInt().coerceIn(left + 1, fullBitmap.width)
        val bottom = bounds.bottom.roundToInt().coerceIn(top + 1, fullBitmap.height)
        return Bitmap.createBitmap(fullBitmap, left, top, right - left, bottom - top)
    }
}
