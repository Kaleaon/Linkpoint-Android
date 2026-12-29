package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartDockedDrawerShapeTest {

    @Test
    fun lcarsStartDockedDrawerShapeMatchesSheetLeadingEdgeShapeAndPreservesNonLcarsPacks() {
        val sampleSize = Size(200f, 100f)
        val density = Density(1f)

        val lcars = CanonicalLayoutPacks.LCARS
        assertEquals(CardStyle.CAP, lcars.look.card)
        val lcarsDrawer = lcars.startDockedDrawerShape()
        assertTrue(
            "LCARS.startDockedDrawerShape must be RoundedCornerShape, got ${lcarsDrawer::class.simpleName}",
            lcarsDrawer is RoundedCornerShape,
        )
        assertEquals(LcarsChromeTokens.Default.sheetLeadingEdgeShape, lcarsDrawer)
        assertEquals(24f, lcarsDrawer.topStart.toPx(sampleSize, density), 0.001f)
        assertEquals(0f, lcarsDrawer.topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(0f, lcarsDrawer.bottomEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(10f, lcarsDrawer.bottomStart.toPx(sampleSize, density), 0.001f)

        // Verify all non-LCARS packs preserve their existing startDockedDrawerShape() contracts.
        for (pack in CanonicalLayoutPacks.ALL) {
            if (pack.look.card == CardStyle.CAP) continue
            val shape = pack.startDockedDrawerShape()
            when {
                pack.look.card == CardStyle.CHAMFER -> {
                    assertTrue("${pack.key} must remain CutCornerShape", shape is CutCornerShape)
                    val expectedPx = pack.cornerMedium.coerceAtLeast(6.dp).value
                    assertEquals(expectedPx, shape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(expectedPx, shape.bottomStart.toPx(sampleSize, density), 0.001f)
                }

                pack.collapsesToZeroCornerRadius -> {
                    assertTrue("${pack.key} must remain RoundedCornerShape", shape is RoundedCornerShape)
                    assertEquals(0f, shape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomStart.toPx(sampleSize, density), 0.001f)
                }

                else -> {
                    assertTrue("${pack.key} must remain RoundedCornerShape", shape is RoundedCornerShape)
                    val expectedPx = pack.cornerMedium.value
                    assertEquals(expectedPx, shape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(expectedPx, shape.bottomStart.toPx(sampleSize, density), 0.001f)
                }
            }
        }
    }
}
