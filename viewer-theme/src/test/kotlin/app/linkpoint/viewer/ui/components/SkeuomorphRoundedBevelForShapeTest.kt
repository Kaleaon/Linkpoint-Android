package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests for [resolveThemedSurfaceCornerRadii],
 * [resolveThemedSurfaceUniformCornerRadius], and [Modifier.skeuomorphRoundedBevelForShape].
 */
class SkeuomorphRoundedBevelForShapeTest {

    private fun Modifier.collectElements(): List<Modifier.Element> = foldIn(mutableListOf()) { acc, element ->
        acc.add(element)
        acc
    }

    @Test
    fun resolveCornerHelpersExtractSymmetricAsymmetricCircularRectangularAndGenericShapes() {
        assertNull(resolveThemedSurfaceCornerRadii(RectangleShape))
        assertNull(resolveThemedSurfaceCornerRadii(CircleShape))
        assertNull(resolveThemedSurfaceCornerRadii(RoundedCornerShape(10.dp)))
        assertNull(resolveThemedSurfaceCornerRadii(GenericShape { _, _ -> }))

        val asymmetric = RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 6.dp,
            bottomEnd = 12.dp,
            bottomStart = 4.dp,
        )
        assertEquals(
            SurfaceCornerRadii(
                topStart = 16.dp,
                topEnd = 6.dp,
                bottomEnd = 12.dp,
                bottomStart = 4.dp,
            ),
            resolveThemedSurfaceCornerRadii(asymmetric),
        )

        assertEquals(0.dp, resolveThemedSurfaceUniformCornerRadius(RectangleShape))
        assertEquals(999.dp, resolveThemedSurfaceUniformCornerRadius(CircleShape))
        assertEquals(999.dp, resolveThemedSurfaceUniformCornerRadius(RoundedCornerShape(999.dp)))
        assertEquals(8.dp, resolveThemedSurfaceUniformCornerRadius(RoundedCornerShape(8.dp)))
        assertEquals(6.dp, resolveThemedSurfaceUniformCornerRadius(CutCornerShape(6.dp)))
        assertNull(resolveThemedSurfaceUniformCornerRadius(asymmetric))
        assertNull(resolveThemedSurfaceUniformCornerRadius(GenericShape { _, _ -> }))
    }

    @Test
    fun skeuomorphRoundedBevelForShapeResolvesRadiiAndHonorsClipToShape() {
        val asymmetric = RoundedCornerShape(
            topStart = 16.dp,
            topEnd = 6.dp,
            bottomEnd = 12.dp,
            bottomStart = 4.dp,
        )
        val generic = GenericShape { _, _ -> }

        val clippedElements = Modifier.skeuomorphRoundedBevelForShape(
            shape = RoundedCornerShape(8.dp),
            fallbackCornerRadius = 10.dp,
            raised = true,
            drawRim = true,
            omitBottomEdgeWhenFlat = false,
            clipToShape = true,
            enabled = true,
        ).collectElements()
        assertEquals(
            "clipToShape = true must attach both clip and RoundedTactileBevelElement",
            2,
            clippedElements.size,
        )
        val clippedBevel = clippedElements.filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(8.dp, clippedBevel.cornerRadius)
        assertEquals(8.dp, clippedBevel.bottomCornerRadius)
        assertNull(clippedBevel.cornerRadii)
        assertTrue(clippedBevel.raised)
        assertTrue(clippedBevel.drawRim)
        assertFalse(clippedBevel.omitBottomEdgeWhenFlat)
        assertTrue(clippedBevel.enabled)

        val unclippedElements = Modifier.skeuomorphRoundedBevelForShape(
            shape = RoundedCornerShape(18.dp),
            fallbackCornerRadius = 10.dp,
            raised = false,
            drawRim = false,
            omitBottomEdgeWhenFlat = false,
            clipToShape = false,
            enabled = false,
        ).collectElements()
        assertEquals(
            "clipToShape = false must attach only RoundedTactileBevelElement without a clip modifier",
            1,
            unclippedElements.size,
        )
        val unclippedBevel = unclippedElements.filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(18.dp, unclippedBevel.cornerRadius)
        assertEquals(18.dp, unclippedBevel.bottomCornerRadius)
        assertNull(unclippedBevel.cornerRadii)
        assertFalse(unclippedBevel.raised)
        assertFalse(unclippedBevel.drawRim)
        assertFalse(unclippedBevel.omitBottomEdgeWhenFlat)
        assertFalse(unclippedBevel.enabled)

        val asymmetricBevel = Modifier.skeuomorphRoundedBevelForShape(
            shape = asymmetric,
            fallbackCornerRadius = 10.dp,
        ).collectElements().filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(
            SurfaceCornerRadii(
                topStart = 16.dp,
                topEnd = 6.dp,
                bottomEnd = 12.dp,
                bottomStart = 4.dp,
            ),
            asymmetricBevel.cornerRadii,
        )
        assertEquals(16.dp, asymmetricBevel.cornerRadius)
        assertEquals(12.dp, asymmetricBevel.bottomCornerRadius)
        assertFalse(asymmetricBevel.omitBottomEdgeWhenFlat)

        val genericBevel = Modifier.skeuomorphRoundedBevelForShape(
            shape = generic,
            fallbackCornerRadius = 14.dp,
        ).collectElements().filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(14.dp, genericBevel.cornerRadius)
        assertEquals(14.dp, genericBevel.bottomCornerRadius)
        assertNull(genericBevel.cornerRadii)

        val rectBevel = Modifier.skeuomorphRoundedBevelForShape(
            shape = RectangleShape,
            fallbackCornerRadius = 10.dp,
        ).collectElements().filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(0.dp, rectBevel.cornerRadius)
        assertEquals(0.dp, rectBevel.bottomCornerRadius)
        assertNull(rectBevel.cornerRadii)
        assertFalse(rectBevel.omitBottomEdgeWhenFlat)

        val circleBevel = Modifier.skeuomorphRoundedBevelForShape(
            shape = CircleShape,
            fallbackCornerRadius = 10.dp,
        ).collectElements().filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(999.dp, circleBevel.cornerRadius)
        assertEquals(999.dp, circleBevel.bottomCornerRadius)
        assertNull(circleBevel.cornerRadii)
    }

    @Test
    fun resolveRoundedTactileBevelRimColorCalibratesAll64PalettesAndMutesDisabledRims() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val expectedFloor = ColorContrast.chromeFloor(highContrast)
            val modeLabel = if (highContrast) "HC" else "AA"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH, highContrast = highContrast)
                val enabledRim = resolveRoundedTactileBevelRimColor(
                    rimColor = null,
                    outlineVariant = cs.outlineVariant,
                    surfaceContainerHigh = cs.surfaceContainerHigh,
                    enabled = true,
                    highContrast = highContrast,
                )
                val disabledRim = resolveRoundedTactileBevelRimColor(
                    rimColor = null,
                    outlineVariant = cs.outlineVariant,
                    surfaceContainerHigh = cs.surfaceContainerHigh,
                    enabled = false,
                    highContrast = highContrast,
                )

                val contrast = ColorContrast.contrastRatio(enabledRim, cs.surfaceContainerHigh)
                if (contrast < expectedFloor) {
                    failures += "${palette.key} [$modeLabel] enabled rim contrast=${"%.2f".format(contrast)} < $expectedFloor"
                }
                if (enabledRim.alpha < 1f) {
                    failures += "${palette.key} [$modeLabel] enabled default rim must be opaque (alpha=${enabledRim.alpha})"
                }
                val expectedDisabledAlpha = enabledRim.alpha * ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE
                if (kotlin.math.abs(disabledRim.alpha - expectedDisabledAlpha) > 0.005f) {
                    failures += "${palette.key} [$modeLabel] disabled rim alpha=${disabledRim.alpha} != $expectedDisabledAlpha"
                }
                if (disabledRim.copy(alpha = enabledRim.alpha) != enabledRim) {
                    failures += "${palette.key} [$modeLabel] disabled rim must preserve RGB channels of enabled rim"
                }
            }
        }

        assertTrue(
            "Rounded tactile bevel rim contrast/muting failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )

        val explicitRim = Color(red = 0.25f, green = 0.50f, blue = 0.75f, alpha = 0.80f)
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        assertEquals(
            explicitRim,
            resolveRoundedTactileBevelRimColor(
                rimColor = explicitRim,
                outlineVariant = cs.outlineVariant,
                surfaceContainerHigh = cs.surfaceContainerHigh,
                enabled = true,
                highContrast = true,
            ),
        )
        val disabledExplicit = resolveRoundedTactileBevelRimColor(
            rimColor = explicitRim,
            outlineVariant = cs.outlineVariant,
            surfaceContainerHigh = cs.surfaceContainerHigh,
            enabled = false,
            highContrast = true,
        )
        assertEquals(
            explicitRim.alpha * ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE,
            disabledExplicit.alpha,
            0.005f,
        )
        assertEquals(explicitRim.copy(alpha = disabledExplicit.alpha), disabledExplicit)
    }
}
