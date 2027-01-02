package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.resolveHighContrastShellRuleWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TacticalStrokeTokensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun standardModePreservesExactBaseStrokeWidths() {
        val tokens = resolveTacticalStrokeTokens(highContrast = false)

        assertEquals(1.dp, tokens.radarGrid)
        assertEquals(1.dp, tokens.radarCrosshair)
        assertEquals(1.6.dp, tokens.radarPerimeter)
        assertEquals(2.2.dp, tokens.radarCardinalTick)
        assertEquals(1.4.dp, tokens.radarDiagonalTick)
        assertEquals(1.4.dp, tokens.radarShoutRing)
        assertEquals(1.5.dp, tokens.radarChatRing)
        assertEquals(1.6.dp, tokens.radarWhisperRing)
        assertEquals(1.25.dp, tokens.snapGridFrame)
        assertEquals(1.dp, tokens.snapGridInterior)
        assertEquals(1.5.dp, tokens.snapCrosshair)
        assertEquals(1.5.dp, tokens.viewportReticle)
        assertEquals(1.25.dp, tokens.safeRectGuide)
        assertEquals(1.25.dp, tokens.lookAtRing)
        assertEquals(1.5.dp, tokens.lookAtSightline)
        assertEquals(1.75.dp, tokens.stylusHoverReticle)
        assertEquals(1.dp, tokens.loupeCrosshair)
        assertEquals(1.5.dp, tokens.loupeInnerReticle)
    }

    @Test
    fun highContrastModeClampsEveryTacticalStrokeToAtLeastTwoDp() {
        val tokens = resolveTacticalStrokeTokens(highContrast = true)
        val allWidths = listOf(
            "radarGrid" to tokens.radarGrid,
            "radarCrosshair" to tokens.radarCrosshair,
            "radarPerimeter" to tokens.radarPerimeter,
            "radarCardinalTick" to tokens.radarCardinalTick,
            "radarDiagonalTick" to tokens.radarDiagonalTick,
            "radarShoutRing" to tokens.radarShoutRing,
            "radarChatRing" to tokens.radarChatRing,
            "radarWhisperRing" to tokens.radarWhisperRing,
            "snapGridFrame" to tokens.snapGridFrame,
            "snapGridInterior" to tokens.snapGridInterior,
            "snapCrosshair" to tokens.snapCrosshair,
            "viewportReticle" to tokens.viewportReticle,
            "safeRectGuide" to tokens.safeRectGuide,
            "lookAtRing" to tokens.lookAtRing,
            "lookAtSightline" to tokens.lookAtSightline,
            "stylusHoverReticle" to tokens.stylusHoverReticle,
            "loupeCrosshair" to tokens.loupeCrosshair,
            "loupeInnerReticle" to tokens.loupeInnerReticle,
        )

        for ((name, width) in allWidths) {
            assertTrue(
                "Expected $name ($width) to be >= 2.dp in High Contrast mode",
                width >= 2.dp,
            )
        }
        assertEquals(2.dp, tokens.radarGrid)
        assertEquals(2.dp, tokens.radarCrosshair)
        assertEquals(2.dp, tokens.radarPerimeter)
        assertEquals(2.2.dp, tokens.radarCardinalTick)
        assertEquals(2.dp, tokens.radarDiagonalTick)
        assertEquals(2.dp, tokens.radarShoutRing)
        assertEquals(2.dp, tokens.radarChatRing)
        assertEquals(2.dp, tokens.radarWhisperRing)
        assertEquals(2.dp, tokens.snapGridFrame)
        assertEquals(2.dp, tokens.snapGridInterior)
        assertEquals(2.dp, tokens.snapCrosshair)
        assertEquals(2.dp, tokens.viewportReticle)
        assertEquals(2.dp, tokens.safeRectGuide)
        assertEquals(2.dp, tokens.lookAtRing)
        assertEquals(2.dp, tokens.lookAtSightline)
        assertEquals(2.dp, tokens.stylusHoverReticle)
        assertEquals(2.dp, tokens.loupeCrosshair)
        assertEquals(2.dp, tokens.loupeInnerReticle)
    }

    @Test
    fun resolverReturnsCachedSingletonInstancesWithoutPerFrameAllocations() {
        assertSame(resolveTacticalStrokeTokens(highContrast = false), resolveTacticalStrokeTokens(highContrast = false))
        assertSame(resolveTacticalStrokeTokens(highContrast = true), resolveTacticalStrokeTokens(highContrast = true))
    }

    @Test
    fun cyberpunkShellRuleAndActiveTabBordersPreserveStandardWidthsAndStepUpInHighContrast() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.CYBERPUNK
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)

        val standardLook = LookResolver.resolve(pack, cs, extra, highContrast = false)
        val standardRuleWidth = resolveHighContrastShellRuleWidth(
            layoutBorderWidth = pack.borderWidth,
            controlBorderWidth = standardLook.controlBorderWidth,
        )
        val standardActiveBorderWidth = (standardRuleWidth * 1.5f).coerceAtLeast(1.5.dp)
        assertEquals(1.dp, standardRuleWidth)
        assertEquals(1.5.dp, standardActiveBorderWidth)
        assertEquals(1.dp, standardLook.borderStroke(cs.primary, width = standardRuleWidth).width)
        assertEquals(1.5.dp, standardLook.borderStroke(cs.primary, width = standardActiveBorderWidth).width)

        val highContrastLook = LookResolver.resolve(pack, cs, extra, highContrast = true)
        val highContrastRuleWidth = resolveHighContrastShellRuleWidth(
            layoutBorderWidth = pack.borderWidth,
            controlBorderWidth = highContrastLook.controlBorderWidth,
        )
        val highContrastActiveBorderWidth = (highContrastRuleWidth * 1.5f).coerceAtLeast(1.5.dp)
        assertEquals(2.dp, highContrastRuleWidth)
        assertEquals(3.dp, highContrastActiveBorderWidth)
        assertEquals(2.dp, highContrastLook.borderStroke(cs.primary, width = highContrastRuleWidth).width)
        assertEquals(3.dp, highContrastLook.borderStroke(cs.primary, width = highContrastActiveBorderWidth).width)
    }
}
