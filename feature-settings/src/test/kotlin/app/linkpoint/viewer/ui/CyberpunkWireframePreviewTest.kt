package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.NavChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CyberpunkWireframePreviewTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun wireframeChamferModeSeparatesCyberpunkAsymmetricFromStargateSymmetric() {
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, wireframeChamferMode(NavChrome.CYBERPUNK))
        assertEquals(ChamferMode.SYMMETRIC_FOUR_CORNER, wireframeChamferMode(NavChrome.STARGATE_COMMAND))
    }

    @Test
    fun cyberpunkWireframeGeometryMirrorsRailHeaderAndViewportInRtl() {
        val width = 48f
        val height = 32f
        val ltr = computeCyberpunkWireframeGeometry(width, height, LayoutDirection.Ltr)
        val rtl = computeCyberpunkWireframeGeometry(width, height, LayoutDirection.Rtl)

        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, ltr.chamferMode)
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, rtl.chamferMode)

        // LTR: rail at left edge (x=2..10), header & viewport to the right (x=12..46).
        assertEquals(2f, ltr.rail.left, 0.01f)
        assertEquals(8f, ltr.rail.width, 0.01f)
        assertEquals(12f, ltr.header.left, 0.01f)
        assertEquals(34f, ltr.header.width, 0.01f)
        assertEquals(12f, ltr.viewport.left, 0.01f)
        assertEquals(34f, ltr.viewport.width, 0.01f)

        // RTL: rail mirrors to right edge (x=38..46), header & viewport sit on left (x=2..36).
        assertEquals(38f, rtl.rail.left, 0.01f)
        assertEquals(8f, rtl.rail.width, 0.01f)
        assertEquals(2f, rtl.header.left, 0.01f)
        assertEquals(34f, rtl.header.width, 0.01f)
        assertEquals(2f, rtl.viewport.left, 0.01f)
        assertEquals(34f, rtl.viewport.width, 0.01f)

        assertTrue(
            "RTL rail must sit strictly to the right of header and viewport",
            rtl.header.left + rtl.header.width < rtl.rail.left &&
                rtl.viewport.left + rtl.viewport.width < rtl.rail.left,
        )
        assertEquals(width - ltr.rail.left, rtl.rail.left + rtl.rail.width, 0.01f)
        assertEquals(width - ltr.header.left, rtl.header.left + rtl.header.width, 0.01f)
        assertEquals(width - ltr.viewport.left, rtl.viewport.left + rtl.viewport.width, 0.01f)
    }

    @Test
    fun cyberpunkWireframeRectsProduceSixVertexAsymmetricPolygonsWhileStargateStaysEightVertexSymmetric() {
        val width = 48f
        val height = 32f
        val ltr = computeCyberpunkWireframeGeometry(width, height, LayoutDirection.Ltr)
        val rtl = computeCyberpunkWireframeGeometry(width, height, LayoutDirection.Rtl)

        val ltrRects = listOf(ltr.outer, ltr.rail, ltr.header, ltr.viewport)
        val rtlRects = listOf(rtl.outer, rtl.rail, rtl.header, rtl.viewport)
        for ((ltrRect, rtlRect) in ltrRects.zip(rtlRects)) {
            val ltrVertices = resolveChamferedRectVertices(
                left = ltrRect.left,
                top = ltrRect.top,
                width = ltrRect.width,
                height = ltrRect.height,
                cutPx = ltrRect.cut,
                chamferMode = ltr.chamferMode,
                layoutDirection = LayoutDirection.Ltr,
            )
            val rtlVertices = resolveChamferedRectVertices(
                left = rtlRect.left,
                top = rtlRect.top,
                width = rtlRect.width,
                height = rtlRect.height,
                cutPx = rtlRect.cut,
                chamferMode = rtl.chamferMode,
                layoutDirection = LayoutDirection.Rtl,
            )
            assertEquals("Cyberpunk LTR polygon must have 6 vertices", 6, ltrVertices.size)
            assertEquals("Cyberpunk RTL polygon must have 6 vertices", 6, rtlVertices.size)

            // LTR has sharp top-left & bottom-right; cut top-right & bottom-left.
            assertTrue(Offset(ltrRect.left, ltrRect.top) in ltrVertices)
            assertTrue(Offset(ltrRect.left + ltrRect.width, ltrRect.top + ltrRect.height) in ltrVertices)
            assertFalse(Offset(ltrRect.left + ltrRect.width, ltrRect.top) in ltrVertices)
            assertFalse(Offset(ltrRect.left, ltrRect.top + ltrRect.height) in ltrVertices)

            // RTL has sharp top-right & bottom-left; cut top-left & bottom-right.
            assertTrue(Offset(rtlRect.left + rtlRect.width, rtlRect.top) in rtlVertices)
            assertTrue(Offset(rtlRect.left, rtlRect.top + rtlRect.height) in rtlVertices)
            assertFalse(Offset(rtlRect.left, rtlRect.top) in rtlVertices)
            assertFalse(Offset(rtlRect.left + rtlRect.width, rtlRect.top + rtlRect.height) in rtlVertices)

            // Exact horizontal mirror symmetry across x = width / 2.
            val mirroredLtr = ltrVertices.map { Offset(width - it.x, it.y) }.toSet()
            assertEquals(mirroredLtr, rtlVertices.toSet())
        }

        // Stargate Command stays 4-corner symmetric (8 vertices, identical in LTR and RTL).
        val stargateMode = wireframeChamferMode(NavChrome.STARGATE_COMMAND)
        val stargateLtr = resolveChamferedRectVertices(
            left = 0f,
            top = 0f,
            width = width,
            height = height,
            cutPx = 3.5f,
            chamferMode = stargateMode,
            layoutDirection = LayoutDirection.Ltr,
        )
        val stargateRtl = resolveChamferedRectVertices(
            left = 0f,
            top = 0f,
            width = width,
            height = height,
            cutPx = 3.5f,
            chamferMode = stargateMode,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertEquals(8, stargateLtr.size)
        assertEquals(stargateLtr, stargateRtl)
    }
}
