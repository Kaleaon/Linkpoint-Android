package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ViewportHoverTooltipCyberpunkCornerTicksTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun cyberpunkTooltipFrameStyleResolvesAsymmetricTwoCornerWithCyberpunkCornerTicks() {
        val palette = Palettes.byKey("cyberpunk")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, cs, highContrast = false)
        val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra, highContrast = false)
        val style = resolveViewportHoverTooltipFrameStyle(
            layout = LayoutPacks.CYBERPUNK,
            look = look,
            colorScheme = cs,
            extraColors = extra,
        )

        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, style.chamferMode)
        assertEquals(SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS, style.surfaceCornerFrame)
    }

    @Test
    fun asymmetricCornerTicksEmitOnlyTopRightAndBottomLeftInLtrAndMirrorInRtl() {
        val left = 10f
        val top = 20f
        val width = 120f
        val height = 44f
        val midX = left + width * 0.5f
        val midY = top + height * 0.5f

        val ltr = resolveTooltipCyberpunkCornerTickSegments(
            left = left,
            top = top,
            width = width,
            height = height,
            cornerSizePx = 8f,
            minCutPx = 2f,
            armLengthPx = 6f,
            strokeWidthPx = 2f,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        val rtl = resolveTooltipCyberpunkCornerTickSegments(
            left = left,
            top = top,
            width = width,
            height = height,
            cornerSizePx = 8f,
            minCutPx = 2f,
            armLengthPx = 6f,
            strokeWidthPx = 2f,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Rtl,
        )

        // 2 cut corners * 3 segments (1 diagonal + 2 arms) = 6 segments.
        assertEquals(6, ltr.size)
        assertEquals(6, rtl.size)

        fun countInQuadrant(
            segments: List<Pair<Offset, Offset>>,
            xIsLeft: Boolean,
            yIsTop: Boolean,
        ): Int = segments.count { (start, end) ->
            val sx = if (xIsLeft) start.x < midX && end.x < midX else start.x > midX && end.x > midX
            val sy = if (yIsTop) start.y < midY && end.y < midY else start.y > midY && end.y > midY
            sx && sy
        }

        // LTR: only topRight and bottomLeft corners receive ticks; topLeft and bottomRight are clean.
        assertEquals("LTR topLeft must have no ticks", 0, countInQuadrant(ltr, xIsLeft = true, yIsTop = true))
        assertEquals("LTR topRight must have 3 tick segments", 3, countInQuadrant(ltr, xIsLeft = false, yIsTop = true))
        assertEquals("LTR bottomLeft must have 3 tick segments", 3, countInQuadrant(ltr, xIsLeft = true, yIsTop = false))
        assertEquals("LTR bottomRight must have no ticks", 0, countInQuadrant(ltr, xIsLeft = false, yIsTop = false))

        // RTL: only topLeft and bottomRight corners receive ticks; topRight and bottomLeft are clean.
        assertEquals("RTL topLeft must have 3 tick segments", 3, countInQuadrant(rtl, xIsLeft = true, yIsTop = true))
        assertEquals("RTL topRight must have no ticks", 0, countInQuadrant(rtl, xIsLeft = false, yIsTop = true))
        assertEquals("RTL bottomLeft must have no ticks", 0, countInQuadrant(rtl, xIsLeft = true, yIsTop = false))
        assertEquals("RTL bottomRight must have 3 tick segments", 3, countInQuadrant(rtl, xIsLeft = false, yIsTop = false))

        // Exact horizontal mirror symmetry between LTR and RTL across x = left + width / 2.
        val right = left + width
        fun normalize(seg: Pair<Offset, Offset>): Set<Offset> = setOf(seg.first, seg.second)
        val mirroredLtr = ltr.map { (a, b) ->
            normalize(Offset(left + right - a.x, a.y) to Offset(left + right - b.x, b.y))
        }.toSet()
        val rtlSet = rtl.map(::normalize).toSet()
        assertEquals("RTL ticks must exactly mirror LTR ticks", mirroredLtr, rtlSet)
    }

    @Test
    fun symmetricModeEmitsAllFourCornersAndNoneModeEmitsEmpty() {
        val symmetric = resolveTooltipCyberpunkCornerTickSegments(
            left = 0f,
            top = 0f,
            width = 100f,
            height = 40f,
            cornerSizePx = 6f,
            chamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(12, symmetric.size)

        val none = resolveTooltipCyberpunkCornerTickSegments(
            left = 0f,
            top = 0f,
            width = 100f,
            height = 40f,
            cornerSizePx = 6f,
            chamferMode = ChamferMode.NONE,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertTrue("ChamferMode.NONE must emit no corner ticks", none.isEmpty())
    }
}
