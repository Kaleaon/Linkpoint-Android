package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LcarsShapesResolutionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun lcarsShapesForBoundsExtraSmallAndSmallWhilePreservingMediumLargeAndPillResolvers() {
        val sampleSize = Size(400f, 120f)
        val density = Density(1f)
        val lcars = LayoutPacks.LCARS

        // Canonical cornerSmall pill token remains 999.dp so LookResolver pill resolvers stay intact.
        assertEquals(999.dp, lcars.cornerSmall)
        assertEquals(22.dp, lcars.cornerMedium)
        assertEquals(28.dp, lcars.cornerLarge)

        val shapes = LayoutPacks.shapesFor(lcars)
        val extraSmall = shapes.extraSmall as RoundedCornerShape
        val small = shapes.small as RoundedCornerShape
        val medium = shapes.medium as RoundedCornerShape
        val large = shapes.large as RoundedCornerShape
        val extraLarge = shapes.extraLarge as RoundedCornerShape

        assertEquals(RoundedCornerShape(LayoutPacks.LCARS_CORNER_EXTRA_SMALL), extraSmall)
        assertEquals(RoundedCornerShape(LayoutPacks.LCARS_CORNER_SMALL), small)
        assertEquals(RoundedCornerShape(lcars.cornerMedium), medium)
        assertEquals(RoundedCornerShape(lcars.cornerLarge), large)
        assertEquals(RoundedCornerShape(lcars.cornerLarge), extraLarge)

        val extraSmallPx = extraSmall.topStart.toPx(sampleSize, density)
        val smallPx = small.topStart.toPx(sampleSize, density)
        val mediumPx = medium.topStart.toPx(sampleSize, density)
        val largePx = large.topStart.toPx(sampleSize, density)
        val extraLargePx = extraLarge.topStart.toPx(sampleSize, density)

        assertEquals(8f, extraSmallPx, 0.001f)
        assertEquals(12f, smallPx, 0.001f)
        assertEquals(22f, mediumPx, 0.001f)
        assertEquals(28f, largePx, 0.001f)
        assertEquals(28f, extraLargePx, 0.001f)
        assertTrue("LCARS extraSmall ($extraSmallPx) must be strictly below medium ($mediumPx)", extraSmallPx < mediumPx)
        assertTrue("LCARS small ($smallPx) must be strictly below medium ($mediumPx)", smallPx < mediumPx)

        // Semantic LookResolver pill shapes for CardStyle.CAP remain full pill shapes.
        assertEquals(LookResolver.PILL_CORNER_SHAPE, LookResolver.buttonShapeFor(lcars))
        assertEquals(LookResolver.PILL_CORNER_SHAPE, LookResolver.badgeShapeFor(lcars))
    }

    @Test
    fun nonLcarsPacksPreserveExistingShapesForContracts() {
        for (pack in LayoutPacks.ALL) {
            if (pack.key == LayoutPacks.LCARS.key) continue
            val shapes = LayoutPacks.shapesFor(pack)
            when {
                pack.key == LayoutPacks.CYBERPUNK.key -> {
                    val expectedSmall = cyberpunkChamferShape(pack.cornerSmall.coerceAtLeast(4.dp))
                    val expectedLarge = cyberpunkChamferShape(pack.cornerLarge.coerceAtLeast(CYBERPUNK_CHAMFER_CUT_SIZE))
                    assertEquals(expectedSmall, shapes.extraSmall)
                    assertEquals(expectedSmall, shapes.small)
                    assertEquals(expectedLarge, shapes.medium)
                    assertEquals(expectedLarge, shapes.large)
                    assertEquals(expectedLarge, shapes.extraLarge)
                }

                pack.look.card == CardStyle.CHAMFER -> {
                    assertEquals(CutCornerShape(pack.cornerSmall.coerceAtLeast(4.dp)), shapes.extraSmall)
                    assertEquals(CutCornerShape(pack.cornerSmall.coerceAtLeast(4.dp)), shapes.small)
                    assertEquals(CutCornerShape(pack.cornerMedium.coerceAtLeast(6.dp)), shapes.medium)
                    assertEquals(CutCornerShape(pack.cornerLarge.coerceAtLeast(8.dp)), shapes.large)
                    assertEquals(CutCornerShape(pack.cornerLarge.coerceAtLeast(8.dp)), shapes.extraLarge)
                }

                pack.key == LayoutPacks.M3_EXPRESSIVE.key -> {
                    assertEquals(RoundedCornerShape(LayoutPacks.M3_EXPRESSIVE_CORNER_EXTRA_SMALL), shapes.extraSmall)
                    assertEquals(RoundedCornerShape(pack.cornerSmall), shapes.small)
                    assertEquals(RoundedCornerShape(pack.cornerMedium), shapes.medium)
                    assertEquals(RoundedCornerShape(pack.cornerLarge), shapes.large)
                    assertEquals(RoundedCornerShape(LayoutPacks.M3_EXPRESSIVE_CORNER_EXTRA_LARGE), shapes.extraLarge)
                }

                else -> {
                    assertEquals(RoundedCornerShape(pack.cornerSmall), shapes.extraSmall)
                    assertEquals(RoundedCornerShape(pack.cornerSmall), shapes.small)
                    assertEquals(RoundedCornerShape(pack.cornerMedium), shapes.medium)
                    assertEquals(RoundedCornerShape(pack.cornerLarge), shapes.large)
                    assertEquals(RoundedCornerShape(pack.cornerLarge), shapes.extraLarge)
                }
            }
        }
    }
}
