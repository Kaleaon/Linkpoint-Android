package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import android.graphics.Canvas as AndroidCanvas

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectedOverlaysDeferredReadsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun projectedScriptErrorOverlayDoesNotRecomposeAcross30CoordinateUpdatesWithMultipleBadges() {
        val metrics = ProjectedScriptErrorCompositionMetrics()
        val id1 = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val id2 = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val id3 = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val badgesFlow = MutableStateFlow(
            listOf(
                ProjectedScriptErrorBadge(id1, "Door Controller", 2, 100f, 180f, 6f),
                ProjectedScriptErrorBadge(id2, "Vendor Kiosk", 1, 200f, 260f, 10f),
                ProjectedScriptErrorBadge(id3, "Particle Lamp", 4, 280f, 340f, 14f),
            ),
        )
        var tappedId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                CompositionLocalProvider(LocalProjectedScriptErrorCompositionMetrics provides metrics) {
                    Box(modifier = Modifier.size(412.dp, 844.dp)) {
                        ProjectedScriptErrorOverlay(
                            badgesFlow = badgesFlow,
                            visible = true,
                            onSelectObject = { tappedId = it },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialCompositions = metrics.overlayCompositions
        val initialBadge1Bounds = composeRule.onNodeWithTag("world_script_error_badge_$id1").getUnclippedBoundsInRoot()

        repeat(30) { frame ->
            val dx = (frame + 1) * 4f
            val dy = (frame + 1) * 3f
            badgesFlow.value = listOf(
                ProjectedScriptErrorBadge(id1, "Door Controller", 2, 100f + dx, 180f + dy, 6f + frame * 0.1f),
                ProjectedScriptErrorBadge(id2, "Vendor Kiosk", 1, 200f + dx, 260f + dy, 10f + frame * 0.1f),
                ProjectedScriptErrorBadge(id3, "Particle Lamp", 4, 280f + dx, 340f + dy, 14f + frame * 0.1f),
            )
            composeRule.waitForIdle()
        }

        assertEquals(
            "ProjectedScriptErrorOverlay must not recompose across 30 coordinate-only updates",
            0,
            metrics.overlayCompositions - initialCompositions,
        )
        val movedBadge1Bounds = composeRule.onNodeWithTag("world_script_error_badge_$id1").getUnclippedBoundsInRoot()
        assertNotEquals(initialBadge1Bounds.left, movedBadge1Bounds.left)

        // Clicking a repositioned badge still dispatches the right objectId.
        val _ = composeRule.onNodeWithTag("world_script_error_badge_$id2").performClick()
        assertEquals(id2, tappedId)

        // Structural change (removing a badge + changing errorCount) updates UI & semantics immediately.
        badgesFlow.value = listOf(
            ProjectedScriptErrorBadge(id1, "Door Controller", 5, 160f, 220f, 6f),
            ProjectedScriptErrorBadge(id3, "Particle Lamp", 4, 280f, 340f, 14f),
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_script_error_badge_$id2").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_script_error_badge_$id1")
            .assertIsDisplayed()
            .assertContentDescriptionContains("5", substring = true)
    }

    @Test
    fun viewportHoverTooltipOverlayDoesNotRecomposeAndReusesTextLayoutAcross30CursorMoves() {
        val metrics = ViewportHoverTooltipCompositionMetrics()
        val hoveredFlow = MutableStateFlow<ViewportHoverTarget?>(
            ViewportHoverTarget(
                label = "Sculpted Chair",
                screenX = 120f,
                screenY = 200f,
            ),
        )

        lateinit var hostView: View
        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                CompositionLocalProvider(LocalViewportHoverTooltipCompositionMetrics provides metrics) {
                    Box(modifier = Modifier.size(412.dp, 844.dp)) {
                        ViewportHoverTooltipOverlay(
                            hoveredTargetFlow = hoveredFlow,
                            visible = true,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertIsDisplayed()
        val drawBitmap = Bitmap.createBitmap(
            hostView.width.coerceAtLeast(1),
            hostView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        val drawCanvas = AndroidCanvas(drawBitmap)
        composeRule.runOnUiThread { hostView.draw(drawCanvas) }
        composeRule.waitForIdle()
        val initialCompositions = metrics.overlayCompositions
        val initialMeasurements = metrics.textMeasurements
        assertEquals("Initial draw should measure tooltip label once", 1, initialMeasurements)

        repeat(30) { frame ->
            hoveredFlow.value = ViewportHoverTarget(
                label = "Sculpted Chair",
                screenX = 120f + (frame + 1) * 5f,
                screenY = 200f + (frame + 1) * 4f,
            )
            composeRule.waitForIdle()
            composeRule.runOnUiThread { hostView.draw(drawCanvas) }
        }

        assertEquals(
            "ViewportHoverTooltipOverlay must not recompose across 30 cursor coordinate updates",
            0,
            metrics.overlayCompositions - initialCompositions,
        )
        assertEquals(
            "ViewportHoverTooltipOverlay must reuse cached TextLayoutResult when only cursor moves",
            initialMeasurements,
            metrics.textMeasurements,
        )

        // Changing label re-measures once without recomposing the overlay.
        hoveredFlow.value = ViewportHoverTarget(
            label = "Wooden Table",
            screenX = 240f,
            screenY = 300f,
        )
        composeRule.waitForIdle()
        composeRule.runOnUiThread { hostView.draw(drawCanvas) }
        assertEquals(0, metrics.overlayCompositions - initialCompositions)
        assertEquals(initialMeasurements + 1, metrics.textMeasurements)

        // Clearing hover target removes the testTag immediately.
        hoveredFlow.value = null
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertDoesNotExist()

        // Blank label also omits the testTag.
        hoveredFlow.value = ViewportHoverTarget(label = "   ", screenX = 150f, screenY = 150f)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertDoesNotExist()
    }

    @Test
    fun hoverTooltipTextLayoutCacheReusesEntryUntilLabelStyleOrWidthChanges() {
        val cache = HoverTooltipTextLayoutCache()
        var measureCalls = 0
        var firstResult: androidx.compose.ui.text.TextLayoutResult? = null
        var reusedResult: androidx.compose.ui.text.TextLayoutResult? = null
        var labelChangedResult: androidx.compose.ui.text.TextLayoutResult? = null
        var styleChangedResult: androidx.compose.ui.text.TextLayoutResult? = null
        var widthChangedResult: androidx.compose.ui.text.TextLayoutResult? = null

        composeRule.setContent {
            val measurer = rememberTextMeasurer(cacheSize = 8)
            val baseStyle = TextStyle(fontSize = 12.sp)
            val altStyle = TextStyle(fontSize = 14.sp)

            firstResult = cache.getOrMeasure("Bench", baseStyle, 200) {
                measureCalls++
                measurer.measure(AnnotatedString("Bench"), style = baseStyle, constraints = Constraints(maxWidth = 200))
            }
            reusedResult = cache.getOrMeasure("Bench", baseStyle, 200) {
                measureCalls++
                measurer.measure(AnnotatedString("Bench"), style = baseStyle, constraints = Constraints(maxWidth = 200))
            }
            labelChangedResult = cache.getOrMeasure("Lamp", baseStyle, 200) {
                measureCalls++
                measurer.measure(AnnotatedString("Lamp"), style = baseStyle, constraints = Constraints(maxWidth = 200))
            }
            styleChangedResult = cache.getOrMeasure("Lamp", altStyle, 200) {
                measureCalls++
                measurer.measure(AnnotatedString("Lamp"), style = altStyle, constraints = Constraints(maxWidth = 200))
            }
            widthChangedResult = cache.getOrMeasure("Lamp", altStyle, 160) {
                measureCalls++
                measurer.measure(AnnotatedString("Lamp"), style = altStyle, constraints = Constraints(maxWidth = 160))
            }
        }

        composeRule.waitForIdle()
        assertSame(firstResult, reusedResult)
        assertNotEquals(firstResult, labelChangedResult)
        assertNotEquals(labelChangedResult, styleChangedResult)
        assertNotEquals(styleChangedResult, widthChangedResult)
        assertEquals(4, measureCalls)
    }
}
