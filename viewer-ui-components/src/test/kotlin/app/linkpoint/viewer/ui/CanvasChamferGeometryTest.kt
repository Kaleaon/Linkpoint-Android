package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.ui.components.SegmentedMeterCornerStyle
import app.linkpoint.viewer.ui.components.resolveSegmentedMeterGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CanvasChamferGeometryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveChamferedRectVerticesBuildsEightVertexOctagonForSymmetricModeInLtrAndRtl() {
        val ltr = resolveChamferedRectVertices(
            left = 10f,
            top = 20f,
            width = 120f,
            height = 40f,
            cutPx = 8f,
            chamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        val rtl = resolveChamferedRectVertices(
            left = 10f,
            top = 20f,
            width = 120f,
            height = 40f,
            cutPx = 8f,
            chamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
            layoutDirection = LayoutDirection.Rtl,
        )

        val expected = listOf(
            Offset(18f, 20f),
            Offset(122f, 20f),
            Offset(130f, 28f),
            Offset(130f, 52f),
            Offset(122f, 60f),
            Offset(18f, 60f),
            Offset(10f, 52f),
            Offset(10f, 28f),
        )
        assertEquals(8, ltr.size)
        assertEquals(expected, ltr)
        assertEquals("SYMMETRIC_FOUR_CORNER must remain identical in RTL", expected, rtl)
    }

    @Test
    fun resolveChamferedRectVerticesBuildsFourVertexRectangleForNoneMode() {
        val ltr = resolveChamferedRectVertices(
            left = 10f,
            top = 20f,
            width = 120f,
            height = 40f,
            cutPx = 8f,
            chamferMode = ChamferMode.NONE,
            layoutDirection = LayoutDirection.Ltr,
        )
        val rtl = resolveChamferedRectVertices(
            left = 10f,
            top = 20f,
            width = 120f,
            height = 40f,
            cutPx = 8f,
            chamferMode = ChamferMode.NONE,
            layoutDirection = LayoutDirection.Rtl,
        )

        val expected = listOf(
            Offset(10f, 20f),
            Offset(130f, 20f),
            Offset(130f, 60f),
            Offset(10f, 60f),
        )
        assertEquals(4, ltr.size)
        assertEquals(expected, ltr)
        assertEquals(expected, rtl)
    }

    @Test
    fun resolveChamferedRectVerticesBuildsSixVertexBladeAndMirrorsInRtlForAsymmetricMode() {
        val left = 10f
        val top = 20f
        val width = 120f
        val height = 40f
        val right = left + width
        val bottom = top + height

        val ltr = resolveChamferedRectVertices(
            left = left,
            top = top,
            width = width,
            height = height,
            cutPx = 8f,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        val rtl = resolveChamferedRectVertices(
            left = left,
            top = top,
            width = width,
            height = height,
            cutPx = 8f,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Rtl,
        )

        // LTR: top-left (10,20) & bottom-right (130,60) sharp; top-right & bottom-left cut by 8px.
        assertEquals(6, ltr.size)
        assertEquals(
            listOf(
                Offset(10f, 20f),
                Offset(122f, 20f),
                Offset(130f, 28f),
                Offset(130f, 60f),
                Offset(18f, 60f),
                Offset(10f, 52f),
            ),
            ltr,
        )
        assertTrue(Offset(left, top) in ltr)
        assertTrue(Offset(right, bottom) in ltr)
        assertFalse(Offset(right, top) in ltr)
        assertFalse(Offset(left, bottom) in ltr)

        // RTL: top-right (130,20) & bottom-left (10,60) sharp; top-left & bottom-right cut by 8px.
        assertEquals(6, rtl.size)
        assertEquals(
            listOf(
                Offset(18f, 20f),
                Offset(130f, 20f),
                Offset(130f, 52f),
                Offset(122f, 60f),
                Offset(10f, 60f),
                Offset(10f, 28f),
            ),
            rtl,
        )
        assertTrue(Offset(right, top) in rtl)
        assertTrue(Offset(left, bottom) in rtl)
        assertFalse(Offset(left, top) in rtl)
        assertFalse(Offset(right, bottom) in rtl)

        // Exact horizontal mirror symmetry across x = (left + right) / 2.
        val mirroredLtr = ltr.map { Offset(left + right - it.x, it.y) }.toSet()
        assertEquals(mirroredLtr, rtl.toSet())
    }

    @Test
    fun resolveChamferedRectVerticesClampsCutToQuarterOfShortestEdge() {
        val vertices = resolveChamferedRectVertices(
            left = 4f,
            top = 6f,
            width = 20f,
            height = 12f,
            cutPx = 99f,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        // min(20, 12) * 0.25 = 3f
        assertEquals(
            listOf(
                Offset(4f, 6f),
                Offset(21f, 6f),
                Offset(24f, 9f),
                Offset(24f, 18f),
                Offset(7f, 18f),
                Offset(4f, 15f),
            ),
            vertices,
        )
    }

    @Test
    fun resolveChamferedCornerTickSegmentsDrawsFourBevelsForSymmetricAndTwoBevelsPlusTwoLBracketsForAsymmetric() {
        val left = 10f
        val top = 20f
        val right = 110f
        val bottom = 80f
        val cut = 8f
        val arm = 18f

        val symmetricLtr = resolveChamferedCornerTickSegments(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            cutPx = cut,
            armEnd = arm,
            chamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        val symmetricRtl = resolveChamferedCornerTickSegments(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            cutPx = cut,
            armEnd = arm,
            chamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertEquals(12, symmetricLtr.size)
        assertEquals(symmetricLtr, symmetricRtl)
        assertEquals(4, symmetricLtr.count { (a, b) -> a.x != b.x && a.y != b.y })

        val asymmetricLtr = resolveChamferedCornerTickSegments(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            cutPx = cut,
            armEnd = arm,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Ltr,
        )
        // 2 cut corners (3 segments each) + 2 uncut L-bracket corners (2 segments each) = 10
        assertEquals(10, asymmetricLtr.size)
        val ltrBevels = asymmetricLtr.filter { (a, b) -> a.x != b.x && a.y != b.y }
        assertEquals(
            listOf(
                Offset(right - cut, top) to Offset(right, top + cut),
                Offset(left, bottom - cut) to Offset(left + cut, bottom),
            ),
            ltrBevels,
        )
        // Uncut top-left and bottom-right L-brackets meet cleanly at exact sharp corners.
        assertTrue((Offset(left, top) to Offset(left, top + arm)) in asymmetricLtr)
        assertTrue((Offset(left, top) to Offset(left + arm, top)) in asymmetricLtr)
        assertTrue((Offset(right - arm, bottom) to Offset(right, bottom)) in asymmetricLtr)
        assertTrue((Offset(right, bottom - arm) to Offset(right, bottom)) in asymmetricLtr)

        val asymmetricRtl = resolveChamferedCornerTickSegments(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            cutPx = cut,
            armEnd = arm,
            chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertEquals(10, asymmetricRtl.size)
        val rtlBevels = asymmetricRtl.filter { (a, b) -> a.x != b.x && a.y != b.y }
        assertEquals(
            listOf(
                Offset(left, top + cut) to Offset(left + cut, top),
                Offset(right - cut, bottom) to Offset(right, bottom - cut),
            ),
            rtlBevels,
        )
        // Uncut top-right and bottom-left L-brackets meet cleanly at exact sharp corners.
        assertTrue((Offset(right - arm, top) to Offset(right, top)) in asymmetricRtl)
        assertTrue((Offset(right, top) to Offset(right, top + arm)) in asymmetricRtl)
        assertTrue((Offset(left, bottom - arm) to Offset(left, bottom)) in asymmetricRtl)
        assertTrue((Offset(left, bottom) to Offset(left + arm, bottom)) in asymmetricRtl)

        val noneSegments = resolveChamferedCornerTickSegments(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            cutPx = cut,
            armEnd = arm,
            chamferMode = ChamferMode.NONE,
            layoutDirection = LayoutDirection.Ltr,
        )
        assertEquals(8, noneSegments.size)
        assertEquals(0, noneSegments.count { (a, b) -> a.x != b.x && a.y != b.y })
    }

    @Test
    fun segmentedMeterGeometryResolvesChamferModeForCyberpunkStargateAndNonChamferPacks() {
        val cyber = resolveSegmentedMeterGeometry(LayoutPacks.CYBERPUNK, LayoutPacks.CYBERPUNK.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.CHAMFER, cyber.cornerStyle)
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, cyber.chamferMode)

        val stargate = resolveSegmentedMeterGeometry(LayoutPacks.STARGATE, LayoutPacks.STARGATE.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.CHAMFER, stargate.cornerStyle)
        assertEquals(ChamferMode.SYMMETRIC_FOUR_CORNER, stargate.chamferMode)

        val metro = resolveSegmentedMeterGeometry(LayoutPacks.METRO, LayoutPacks.METRO.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.SHARP, metro.cornerStyle)
        assertEquals(ChamferMode.NONE, metro.chamferMode)

        val polished = resolveSegmentedMeterGeometry(LayoutPacks.POLISHED, LayoutPacks.POLISHED.cornerProfile, 8.dp)
        assertEquals(SegmentedMeterCornerStyle.ROUNDED, polished.cornerStyle)
        assertEquals(ChamferMode.NONE, polished.chamferMode)
    }
}
