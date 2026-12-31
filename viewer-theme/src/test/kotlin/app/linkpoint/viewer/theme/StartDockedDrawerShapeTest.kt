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
                pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER -> {
                    assertTrue("${pack.key} must remain CutCornerShape", shape is CutCornerShape)
                    assertEquals(
                        CutCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
                        shape,
                    )
                    assertEquals(0f, shape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(8f, shape.bottomStart.toPx(sampleSize, density), 0.001f)
                }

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

    @Test
    fun centralizedChamferHelpersEmitAsymmetricCyberpunkAndSymmetricStargateShapes() {
        val cyberpunk = LayoutPacks.CYBERPUNK
        val stargate = LayoutPacks.STARGATE

        assertEquals(
            CutCornerShape(topStart = 0.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            resolveSheetTopShape(cyberpunk),
        )
        assertEquals(
            CutCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            resolveSheetTopShape(stargate),
        )

        assertEquals(
            CutCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
            resolveSheetLeadingEdgeShape(cyberpunk),
        )
        assertEquals(
            CutCornerShape(topStart = 8.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
            resolveSheetLeadingEdgeShape(stargate),
        )

        assertEquals(
            CutCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
            cyberpunk.startDockedDrawerShape(),
        )
        assertEquals(
            CutCornerShape(topStart = 6.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 6.dp),
            stargate.startDockedDrawerShape(),
        )

        assertEquals(cyberpunkChamferShape(2.dp), cyberpunk.dragHandleShape())
        assertEquals(CutCornerShape(2.dp), stargate.dragHandleShape())
    }
}
