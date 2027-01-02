package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FloorplanDocument
import app.linkpoint.core.scene.FloorplanEditorTool
import app.linkpoint.core.scene.FloorplanPoint
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BuildStudioCanvasStrokeTokenMigrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun buildStudioCanvasStrokeTokensObeyTerminalAndHighContrastContracts() {
        val ink = Palettes.byKey("ink")
        val termStdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdLook = LookResolver.resolve(LayoutPacks.TERMINAL, termStdCs, termStdExtra, highContrast = false)
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.25.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.5.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 2.5.dp))
        assertEquals(termStdCs.primary, termStdLook.wireframeInactiveBorderColor(termStdCs))

        val termHcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcLook = LookResolver.resolve(LayoutPacks.TERMINAL, termHcCs, termHcExtra, highContrast = true)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.25.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.5.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 2.5.dp) >= 2.dp)
        assertEquals(termHcCs.primary, termHcLook.wireframeInactiveBorderColor(termHcCs))
    }

    @Test
    fun viewportColorLoupeDialogComposesInTerminalHighContrastMode() {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFF336699.toInt())
        }
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = true,
            ) {
                ViewportColorLoupeDialog(
                    snapshotBitmap = bitmap,
                    onColorSelected = {},
                    onDismiss = {},
                    recycleOnDispose = false,
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("viewport_loupe_canvas").assertIsDisplayed()
        bitmap.recycle()
    }

    @Test
    fun floorplanCanvasComposesInTerminalHighContrastMode() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = true,
            ) {
                FloorplanCanvas(
                    document = FloorplanDocument(),
                    activeTool = FloorplanEditorTool.DRAW_WALL,
                    gridSettings = BuildGridSettings(),
                    chainAnchor = FloorplanPoint(0f, 0f),
                    onCanvasTapMeters = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floorplan_canvas").assertIsDisplayed()
    }
}
