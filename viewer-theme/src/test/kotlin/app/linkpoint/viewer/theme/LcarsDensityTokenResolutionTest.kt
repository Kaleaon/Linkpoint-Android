package app.linkpoint.viewer.theme

import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * JVM unit tests verifying density-scaled [LcarsChromeTokens] resolution and threading across
 * [LookResolver.lcarsTokensFor], [LookSurfaceAndBorderResolver], and [LookFloaterChromeResolver].
 */
class LcarsDensityTokenResolutionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val probeSize = Size(400f, 200f)
    private val density = Density(1f)
    private val palette = Palettes.byKey("lcars_tng")

    private fun lcarsWith(profile: DensityProfile): LayoutPack = LayoutPacks.LCARS.copy(densityProfile = profile)

    private fun RoundedCornerShape.cornersPx(): List<Float> = listOf(
        topStart.toPx(probeSize, density),
        topEnd.toPx(probeSize, density),
        bottomEnd.toPx(probeSize, density),
        bottomStart.toPx(probeSize, density),
    )

    @Test
    fun standardDensityLcarsTokensMatchDefaultExactly() {
        val standard = LookResolver.lcarsTokensFor(lcarsWith(DensityProfile.STANDARD))
        val defaults = LcarsChromeTokens.Default

        assertEquals(defaults.sweepDeskBottomCornerDelta, standard.sweepDeskBottomCornerDelta)
        assertEquals(defaults.floaterElbowBadgeMaxCapRadius, standard.floaterElbowBadgeMaxCapRadius)
        assertEquals(defaults.panelShape, standard.panelShape)
        assertEquals(defaults.sheetTopShape, standard.sheetTopShape)
        assertEquals(defaults.sheetLeadingEdgeShape, standard.sheetLeadingEdgeShape)
        assertEquals(defaults.inputShape, standard.inputShape)

        val standardPack = lcarsWith(DensityProfile.STANDARD)
        assertEquals(defaults.panelShape, LookResolver.panelShapeFor(standardPack))
        assertEquals(defaults.sheetTopShape, LookResolver.sheetTopShapeFor(standardPack))
        assertEquals(defaults.sheetLeadingEdgeShape, LookResolver.sheetLeadingEdgeShapeFor(standardPack))
        assertEquals(defaults.inputShape, LookResolver.inputShapeFor(standardPack))
    }

    @Test
    fun allSixLcarsTokensScaleMonotonicallyAcrossDensityProfiles() {
        val compact = LookResolver.lcarsTokensFor(lcarsWith(DensityProfile.COMPACT))
        val standard = LookResolver.lcarsTokensFor(lcarsWith(DensityProfile.STANDARD))
        val comfortable = LookResolver.lcarsTokensFor(lcarsWith(DensityProfile.COMFORTABLE))

        // 1. sweepDeskBottomCornerDelta (8.dp * scale)
        assertEquals(8.dp * 0.90f, compact.sweepDeskBottomCornerDelta)
        assertEquals(8.dp, standard.sweepDeskBottomCornerDelta)
        assertEquals(8.dp * 1.15f, comfortable.sweepDeskBottomCornerDelta)
        assertTrue(compact.sweepDeskBottomCornerDelta < standard.sweepDeskBottomCornerDelta)
        assertTrue(standard.sweepDeskBottomCornerDelta < comfortable.sweepDeskBottomCornerDelta)

        // 2. floaterElbowBadgeMaxCapRadius (24.dp * scale)
        assertEquals(24.dp * 0.90f, compact.floaterElbowBadgeMaxCapRadius)
        assertEquals(24.dp, standard.floaterElbowBadgeMaxCapRadius)
        assertEquals(24.dp * 1.15f, comfortable.floaterElbowBadgeMaxCapRadius)
        assertTrue(compact.floaterElbowBadgeMaxCapRadius < standard.floaterElbowBadgeMaxCapRadius)
        assertTrue(standard.floaterElbowBadgeMaxCapRadius < comfortable.floaterElbowBadgeMaxCapRadius)

        // 3. panelShape (24/10/10/24 * scale)
        val compactPanel = (compact.panelShape as RoundedCornerShape).cornersPx()
        val standardPanel = (standard.panelShape as RoundedCornerShape).cornersPx()
        val comfortablePanel = (comfortable.panelShape as RoundedCornerShape).cornersPx()
        for (i in 0..3) {
            assertTrue("panelShape corner $i must scale COMPACT < STANDARD", compactPanel[i] < standardPanel[i])
            assertTrue("panelShape corner $i must scale STANDARD < COMFORTABLE", standardPanel[i] < comfortablePanel[i])
        }

        // 4. sheetTopShape (24/10/0/0 * scale)
        val compactSheetTop = (compact.sheetTopShape as RoundedCornerShape).cornersPx()
        val standardSheetTop = (standard.sheetTopShape as RoundedCornerShape).cornersPx()
        val comfortableSheetTop = (comfortable.sheetTopShape as RoundedCornerShape).cornersPx()
        assertTrue(compactSheetTop[0] < standardSheetTop[0] && standardSheetTop[0] < comfortableSheetTop[0])
        assertTrue(compactSheetTop[1] < standardSheetTop[1] && standardSheetTop[1] < comfortableSheetTop[1])
        assertEquals(0f, compactSheetTop[2], 0.001f)
        assertEquals(0f, compactSheetTop[3], 0.001f)
        assertEquals(0f, comfortableSheetTop[2], 0.001f)
        assertEquals(0f, comfortableSheetTop[3], 0.001f)

        // 5. sheetLeadingEdgeShape (24/0/0/10 * scale)
        val compactLeading = (compact.sheetLeadingEdgeShape as RoundedCornerShape).cornersPx()
        val standardLeading = (standard.sheetLeadingEdgeShape as RoundedCornerShape).cornersPx()
        val comfortableLeading = (comfortable.sheetLeadingEdgeShape as RoundedCornerShape).cornersPx()
        assertTrue(compactLeading[0] < standardLeading[0] && standardLeading[0] < comfortableLeading[0])
        assertTrue(compactLeading[3] < standardLeading[3] && standardLeading[3] < comfortableLeading[3])
        assertEquals(0f, compactLeading[1], 0.001f)
        assertEquals(0f, compactLeading[2], 0.001f)
        assertEquals(0f, comfortableLeading[1], 0.001f)
        assertEquals(0f, comfortableLeading[2], 0.001f)

        // 6. inputShape (6/999/999/6 * scale, pill caps stay 999.dp)
        val compactInput = (compact.inputShape as RoundedCornerShape).cornersPx()
        val standardInput = (standard.inputShape as RoundedCornerShape).cornersPx()
        val comfortableInput = (comfortable.inputShape as RoundedCornerShape).cornersPx()
        assertTrue(compactInput[0] < standardInput[0] && standardInput[0] < comfortableInput[0])
        assertTrue(compactInput[3] < standardInput[3] && standardInput[3] < comfortableInput[3])
        assertEquals(999f, compactInput[1], 0.001f)
        assertEquals(999f, compactInput[2], 0.001f)
        assertEquals(999f, comfortableInput[1], 0.001f)
        assertEquals(999f, comfortableInput[2], 0.001f)
    }

    @Test
    fun allFourShapeResolversAndLookResolveUseDensityScaledLcarsTokens() {
        val compactPack = lcarsWith(DensityProfile.COMPACT)
        val standardPack = lcarsWith(DensityProfile.STANDARD)
        val comfortablePack = lcarsWith(DensityProfile.COMFORTABLE)

        for (pack in listOf(compactPack, standardPack, comfortablePack)) {
            val expected = LookResolver.lcarsTokensFor(pack)
            assertEquals(expected.panelShape, resolvePanelShape(pack))
            assertEquals(expected.panelShape, LookResolver.panelShapeFor(pack))
            assertEquals(expected.sheetTopShape, resolveSheetTopShape(pack))
            assertEquals(expected.sheetTopShape, LookResolver.sheetTopShapeFor(pack))
            assertEquals(expected.sheetLeadingEdgeShape, resolveSheetLeadingEdgeShape(pack))
            assertEquals(expected.sheetLeadingEdgeShape, LookResolver.sheetLeadingEdgeShapeFor(pack))
            assertEquals(expected.inputShape, resolveInputShape(pack))
            assertEquals(expected.inputShape, LookResolver.inputShapeFor(pack))

            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolved = LookResolver.resolve(pack, cs, extra)
            assertEquals(expected.panelShape, resolved.panelShape)
            assertEquals(expected.inputShape, resolved.inputShape)
        }

        // Explicit lcars override parameter is honored by all four shape helpers.
        val customLcars = LookResolver.lcarsTokensFor(comfortablePack)
        assertEquals(customLcars.panelShape, LookResolver.panelShapeFor(compactPack, customLcars))
        assertEquals(customLcars.sheetTopShape, LookResolver.sheetTopShapeFor(compactPack, customLcars))
        assertEquals(customLcars.sheetLeadingEdgeShape, LookResolver.sheetLeadingEdgeShapeFor(compactPack, customLcars))
        assertEquals(customLcars.inputShape, LookResolver.inputShapeFor(compactPack, customLcars))
    }

    @Test
    fun resolveFloaterChromeScalesSweepDeskGeometryAndClampsEdgeCases() {
        val compactPack = lcarsWith(DensityProfile.COMPACT)
        val standardPack = lcarsWith(DensityProfile.STANDARD)
        val comfortablePack = lcarsWith(DensityProfile.COMFORTABLE)

        fun resolveExpanded(pack: LayoutPack, panelRadius: Dp = 30.dp): ResolvedFloaterChrome {
            val cs = buildLinkpointColorScheme(palette, pack)
            val adaptation = pack.desktopAdaptation.copy(
                windowChrome = pack.desktopAdaptation.windowChrome.copy(panelRadius = panelRadius),
            )
            return LookResolver.resolveFloaterChrome(
                layout = pack,
                colorScheme = cs,
                isActive = true,
                isShaded = false,
                desktopAdaptation = adaptation,
            )
        }

        val compactChrome = resolveExpanded(compactPack)
        val standardChrome = resolveExpanded(standardPack)
        val comfortableChrome = resolveExpanded(comfortablePack)

        // Larger density delta subtracts more from topRadius (30.dp), so bottomCornerRadius decreases monotonically.
        assertEquals(30.dp - (8.dp * 0.90f), compactChrome.bottomCornerRadius)
        assertEquals(30.dp - 8.dp, standardChrome.bottomCornerRadius)
        assertEquals(30.dp - (8.dp * 1.15f), comfortableChrome.bottomCornerRadius)
        assertTrue(compactChrome.bottomCornerRadius > standardChrome.bottomCornerRadius)
        assertTrue(standardChrome.bottomCornerRadius > comfortableChrome.bottomCornerRadius)

        // With panelRadius = 30.dp > maxCapRadius, elbow badge cap clamps to density-scaled floaterElbowBadgeMaxCapRadius.
        val compactCapPx = (compactChrome.elbowBadge.shape as RoundedCornerShape).topStart.toPx(probeSize, density)
        val standardCapPx = (standardChrome.elbowBadge.shape as RoundedCornerShape).topStart.toPx(probeSize, density)
        val comfortableCapPx = (comfortableChrome.elbowBadge.shape as RoundedCornerShape).topStart.toPx(probeSize, density)
        assertEquals((24.dp * 0.90f).value, compactCapPx, 0.001f)
        assertEquals(24f, standardCapPx, 0.001f)
        assertEquals((24.dp * 1.15f).value, comfortableCapPx, 0.001f)
        assertTrue(compactCapPx < standardCapPx && standardCapPx < comfortableCapPx)

        // Titlebar end padding scales monotonically via threaded lcars.sweepDeskTitleBarEndPadding.
        val compactEndPad = compactChrome.titleBarPadding.calculateEndPadding(LayoutDirection.Ltr)
        val standardEndPad = standardChrome.titleBarPadding.calculateEndPadding(LayoutDirection.Ltr)
        val comfortableEndPad = comfortableChrome.titleBarPadding.calculateEndPadding(LayoutDirection.Ltr)
        assertTrue(compactEndPad < standardEndPad && standardEndPad < comfortableEndPad)

        // Edge case 1: topRadius <= sweepDeskBottomCornerDelta clamps bottomCornerRadius to 0.dp.
        val clampedBottomChrome = resolveExpanded(comfortablePack, panelRadius = 6.dp)
        assertEquals(0.dp, clampedBottomChrome.bottomCornerRadius)

        // Edge case 2: panelRadius <= 0.dp resolves elbowBadge.shape to RectangleShape.
        val zeroRadiusChrome = resolveExpanded(comfortablePack, panelRadius = 0.dp)
        assertEquals(RectangleShape, zeroRadiusChrome.shape)
        assertEquals(RectangleShape, zeroRadiusChrome.elbowBadge.shape)
    }

    @Test
    fun nonLcarsPacksRemainUnaffectedByLcarsDensityScaling() {
        for (pack in LayoutPacks.ALL) {
            if (pack.look.card == CardStyle.CAP || pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) continue
            val compactPack = pack.copy(densityProfile = DensityProfile.COMPACT)
            val comfortablePack = pack.copy(densityProfile = DensityProfile.COMFORTABLE)

            assertEquals("${pack.key} panelShape", LookResolver.panelShapeFor(compactPack), LookResolver.panelShapeFor(comfortablePack))
            assertEquals("${pack.key} sheetTopShape", LookResolver.sheetTopShapeFor(compactPack), LookResolver.sheetTopShapeFor(comfortablePack))
            assertEquals(
                "${pack.key} sheetLeadingEdgeShape",
                LookResolver.sheetLeadingEdgeShapeFor(compactPack),
                LookResolver.sheetLeadingEdgeShapeFor(comfortablePack),
            )
            assertEquals("${pack.key} inputShape", LookResolver.inputShapeFor(compactPack), LookResolver.inputShapeFor(comfortablePack))
        }
    }
}
