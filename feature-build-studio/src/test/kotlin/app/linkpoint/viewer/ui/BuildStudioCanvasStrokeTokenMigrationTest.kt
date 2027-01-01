package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class BuildStudioCanvasStrokeTokenMigrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun readBuildStudioSource(fileName: String): String {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/$fileName"),
            File("feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/$fileName"),
        )
        return candidates.first { it.isFile }.readText()
    }

    @Test
    fun uvCanvasAndColorLoupeUseSharedCanvasStrokeResolverWithoutHardcodedThinStrokes() {
        val uvSource = readBuildStudioSource("BuildStudioUvCanvas.kt")
        assertTrue(
            "BuildStudioUvCanvas.kt must use resolveThemedCanvasStrokeWidth",
            uvSource.contains("resolveThemedCanvasStrokeWidth("),
        )
        assertFalse(
            "BuildStudioUvCanvas.kt must not hardcode 1.25.dp.toPx() or 1.5.dp.toPx() strokes",
            uvSource.contains("width = 1.25.dp.toPx()") ||
                uvSource.contains("width = 1.5.dp.toPx()") ||
                uvSource.contains("strokeWidth = 1.5.dp.toPx()"),
        )

        val loupeSource = readBuildStudioSource("ViewportColorLoupeDialog.kt")
        assertTrue(
            "ViewportColorLoupeDialog.kt must use resolveThemedCanvasStrokeWidth",
            loupeSource.contains("resolveThemedCanvasStrokeWidth("),
        )
        assertFalse(
            "ViewportColorLoupeDialog.kt must not hardcode 1.5.dp.toPx() strokes",
            loupeSource.contains("width = 1.5.dp.toPx()") ||
                loupeSource.contains("strokeWidth = 1.5.dp.toPx()"),
        )

        val ink = Palettes.byKey("ink")
        val termStdCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = false)
        val termStdLook = LookResolver.resolve(LayoutPacks.TERMINAL, termStdCs, termStdExtra, highContrast = false)
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.25.dp))
        assertEquals(1.dp, resolveThemedCanvasStrokeWidth(termStdLook, 1.5.dp))

        val termHcCs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcExtra = buildLinkpointExtraColors(ink, LayoutPacks.TERMINAL, highContrast = true)
        val termHcLook = LookResolver.resolve(LayoutPacks.TERMINAL, termHcCs, termHcExtra, highContrast = true)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.25.dp) >= 2.dp)
        assertTrue(resolveThemedCanvasStrokeWidth(termHcLook, 1.5.dp) >= 2.dp)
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
}
