package app.linkpoint.viewer.theme

import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Modifier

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
        assertEquals(defaults.floaterElbowSeparatorWidth, standard.floaterElbowSeparatorWidth)
        assertEquals(defaults.worldTopBarVerticalPadding, standard.worldTopBarVerticalPadding)
        assertEquals(defaults.codeBadgeDefaultVerticalPadding, standard.codeBadgeDefaultVerticalPadding)
        assertEquals(defaults.worldBadgeBaseTextWidth, standard.worldBadgeBaseTextWidth)
        assertEquals(defaults.elbowLabelHorizontalPadding, standard.elbowLabelHorizontalPadding)
        assertEquals(defaults.elbowLabelMeasurementBuffer, standard.elbowLabelMeasurementBuffer)
        assertEquals(defaults.railTwoRowMinHeight, standard.railTwoRowMinHeight)
        assertEquals(defaults.railTwoRowMinVerticalPadding, standard.railTwoRowMinVerticalPadding)
        assertEquals(defaults.panelShape, standard.panelShape)
        assertEquals(defaults.sheetTopShape, standard.sheetTopShape)
        assertEquals(defaults.sheetLeadingEdgeShape, standard.sheetLeadingEdgeShape)
        assertEquals(defaults.inputShape, standard.inputShape)
        assertEquals(defaults.multilineInputShape, standard.multilineInputShape)

        val standardPack = lcarsWith(DensityProfile.STANDARD)
        assertEquals(defaults.panelShape, LookResolver.panelShapeFor(standardPack))
        assertEquals(defaults.sheetTopShape, LookResolver.sheetTopShapeFor(standardPack))
        assertEquals(defaults.sheetLeadingEdgeShape, LookResolver.sheetLeadingEdgeShapeFor(standardPack))
        assertEquals(defaults.inputShape, LookResolver.inputShapeFor(standardPack))
        assertEquals(defaults.multilineInputShape, LookResolver.multilineInputShapeFor(standardPack))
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

        // 7. multilineInputShape (6/12/12/6 * scale)
        val compactMultiline = (compact.multilineInputShape as RoundedCornerShape).cornersPx()
        val standardMultiline = (standard.multilineInputShape as RoundedCornerShape).cornersPx()
        val comfortableMultiline = (comfortable.multilineInputShape as RoundedCornerShape).cornersPx()
        for (i in 0..3) {
            assertTrue("multilineInputShape corner $i must scale COMPACT < STANDARD", compactMultiline[i] < standardMultiline[i])
            assertTrue("multilineInputShape corner $i must scale STANDARD < COMFORTABLE", standardMultiline[i] < comfortableMultiline[i])
        }
        assertEquals((6.dp * 0.90f).value, compactMultiline[0], 0.001f)
        assertEquals((12.dp * 0.90f).value, compactMultiline[1], 0.001f)
        assertEquals((12.dp * 1.15f).value, comfortableMultiline[1], 0.001f)

        // 8. floaterElbowSeparatorWidth ((2.dp * scale).coerceAtLeast(1.dp)) & worldTopBarVerticalPadding (16.dp * scale)
        assertEquals(2.dp * 0.90f, compact.floaterElbowSeparatorWidth)
        assertEquals(2.dp, standard.floaterElbowSeparatorWidth)
        assertEquals(2.dp * 1.15f, comfortable.floaterElbowSeparatorWidth)
        assertTrue(compact.floaterElbowSeparatorWidth >= 1.dp)
        assertTrue(compact.floaterElbowSeparatorWidth < standard.floaterElbowSeparatorWidth)
        assertTrue(standard.floaterElbowSeparatorWidth < comfortable.floaterElbowSeparatorWidth)

        assertEquals(16.dp * 0.90f, compact.worldTopBarVerticalPadding)
        assertEquals(16.dp, standard.worldTopBarVerticalPadding)
        assertEquals(16.dp * 1.15f, comfortable.worldTopBarVerticalPadding)
        assertTrue(compact.worldTopBarVerticalPadding < standard.worldTopBarVerticalPadding)
        assertTrue(standard.worldTopBarVerticalPadding < comfortable.worldTopBarVerticalPadding)
    }

    @Test
    fun allLcarsChromeTokenDpFieldsScaleMonotonicallyAcrossDensityProfiles() {
        val compact = LookResolver.lcarsTokensFor(lcarsWith(DensityProfile.COMPACT))
        val standard = LookResolver.lcarsTokensFor(lcarsWith(DensityProfile.STANDARD))
        val comfortable = LookResolver.lcarsTokensFor(lcarsWith(DensityProfile.COMFORTABLE))

        // Derive the Kotlin inline-value-class mangled suffix for Dp getters dynamically so
        // only Dp properties are inspected (excluding non-Dp Float fields like hudChipInactiveAlpha).
        val methods = LcarsChromeTokens::class.java.declaredMethods
        val dpGetterSuffix = methods
            .first { it.name.startsWith("getElbowOuterRadius-") && it.parameterCount == 0 }
            .name
            .removePrefix("getElbowOuterRadius")
        val methodsByName = methods
            .filter {
                !Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    it.returnType == Float::class.javaPrimitiveType &&
                    it.name.endsWith(dpGetterSuffix)
            }
            .associateBy { it.name }

        val dpGetters = LcarsChromeTokens::class.java.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) }
            .mapNotNull { field ->
                val getterName = "get${field.name.replaceFirstChar { it.uppercaseChar() }}$dpGetterSuffix"
                methodsByName[getterName]?.let { method -> field.name to method }
            }

        assertTrue(
            "Expected at least 94 Dp properties on LcarsChromeTokens, found ${dpGetters.size}",
            dpGetters.size >= 94,
        )

        for ((name, getter) in dpGetters) {
            val compactVal = getter.invoke(compact) as Float
            val standardVal = getter.invoke(standard) as Float
            val comfortableVal = getter.invoke(comfortable) as Float
            assertTrue(
                "$name must satisfy compact ($compactVal) <= standard ($standardVal)",
                compactVal <= standardVal,
            )
            assertTrue(
                "$name must satisfy standard ($standardVal) <= comfortable ($comfortableVal)",
                standardVal <= comfortableVal,
            )
            assertTrue(
                "$name must scale strictly between compact ($compactVal) and comfortable ($comfortableVal)",
                compactVal < comfortableVal,
            )
        }

        // Exact assertions for progressCircularStrokeWidth, progressCircularMinStrokeWidth, and activeTabIndicatorHeight.
        assertEquals(4.dp * 0.90f, compact.progressCircularStrokeWidth)
        assertEquals(4.dp, standard.progressCircularStrokeWidth)
        assertEquals(4.dp * 1.15f, comfortable.progressCircularStrokeWidth)

        assertEquals((2.dp * 0.90f).coerceAtLeast(1.dp), compact.progressCircularMinStrokeWidth)
        assertEquals(2.dp, standard.progressCircularMinStrokeWidth)
        assertEquals((2.dp * 1.15f).coerceAtLeast(1.dp), comfortable.progressCircularMinStrokeWidth)
        assertTrue(compact.progressCircularMinStrokeWidth >= 1.dp)

        assertEquals(3.dp * 0.90f, compact.activeTabIndicatorHeight)
        assertEquals(3.dp, standard.activeTabIndicatorHeight)
        assertEquals(3.dp * 1.15f, comfortable.activeTabIndicatorHeight)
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
            assertEquals(expected.multilineInputShape, resolveMultilineInputShape(pack))
            assertEquals(expected.multilineInputShape, LookResolver.multilineInputShapeFor(pack))

            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolved = LookResolver.resolve(pack, cs, extra)
            assertEquals(expected.panelShape, resolved.panelShape)
            assertEquals(expected.inputShape, resolved.inputShape)
            assertEquals(expected.multilineInputShape, resolved.multilineInputShape)
        }

        // Explicit lcars override parameter is honored by all five shape helpers.
        val customLcars = LookResolver.lcarsTokensFor(comfortablePack)
        assertEquals(customLcars.panelShape, LookResolver.panelShapeFor(compactPack, customLcars))
        assertEquals(customLcars.sheetTopShape, LookResolver.sheetTopShapeFor(compactPack, customLcars))
        assertEquals(customLcars.sheetLeadingEdgeShape, LookResolver.sheetLeadingEdgeShapeFor(compactPack, customLcars))
        assertEquals(customLcars.inputShape, LookResolver.inputShapeFor(compactPack, customLcars))
        assertEquals(customLcars.multilineInputShape, LookResolver.multilineInputShapeFor(compactPack, customLcars))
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

        // Elbow badge separatorWidth scales monotonically with lcars.floaterElbowSeparatorWidth.
        assertEquals(2.dp * 0.90f, compactChrome.elbowBadge.separatorWidth)
        assertEquals(2.dp, standardChrome.elbowBadge.separatorWidth)
        assertEquals(2.dp * 1.15f, comfortableChrome.elbowBadge.separatorWidth)
        assertTrue(compactChrome.elbowBadge.separatorWidth < standardChrome.elbowBadge.separatorWidth)
        assertTrue(standardChrome.elbowBadge.separatorWidth < comfortableChrome.elbowBadge.separatorWidth)

        // Non-LCARS floater with elbowBadgeVisible == false keeps separatorWidth == 0.dp.
        val nonLcarsPack = LayoutPacks.WIN95
        val nonLcarsCs = buildLinkpointColorScheme(palette, nonLcarsPack)
        val nonLcarsChrome = LookResolver.resolveFloaterChrome(
            layout = nonLcarsPack,
            colorScheme = nonLcarsCs,
            isActive = true,
            isShaded = false,
            desktopAdaptation = nonLcarsPack.desktopAdaptation,
        )
        assertEquals(false, nonLcarsChrome.elbowBadge.visible)
        assertEquals(0.dp, nonLcarsChrome.elbowBadge.separatorWidth)
    }

    @Test
    fun screenHeaderStyleReadsSweepTitleLetterSpacingFromLcarsTokens() {
        val typography = androidx.compose.material3.Typography()
        for (profile in DensityProfile.entries) {
            val pack = lcarsWith(profile)
            val cs = buildLinkpointColorScheme(palette, pack)
            val expectedTokens = LookResolver.lcarsTokensFor(pack)
            val header = LookResolver.resolveScreenHeaderStyle(pack, cs, typography)
            assertEquals(expectedTokens.sweepTitleLetterSpacing, header.titleStyle.letterSpacing)

            val customTokens = expectedTokens.copy(sweepTitleLetterSpacing = 2.2.sp)
            val customHeader = LookResolver.resolveScreenHeaderStyle(pack, cs, typography, lcars = customTokens)
            assertEquals(2.2.sp, customHeader.titleStyle.letterSpacing)
        }
    }

    @Test
    fun nonLcarsPacksRemainUnaffectedByLcarsDensityScaling() {
        val typography = androidx.compose.material3.Typography()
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
            assertEquals(
                "${pack.key} multilineInputShape",
                LookResolver.multilineInputShapeFor(compactPack),
                LookResolver.multilineInputShapeFor(comfortablePack),
            )
            val csCompact = buildLinkpointColorScheme(palette, compactPack)
            val csComfortable = buildLinkpointColorScheme(palette, comfortablePack)
            assertEquals(
                "${pack.key} screen header letterSpacing",
                LookResolver.resolveScreenHeaderStyle(compactPack, csCompact, typography).titleStyle.letterSpacing,
                LookResolver.resolveScreenHeaderStyle(comfortablePack, csComfortable, typography).titleStyle.letterSpacing,
            )
        }
    }
}
