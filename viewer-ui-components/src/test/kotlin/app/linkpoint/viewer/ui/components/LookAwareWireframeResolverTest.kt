package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.resolveParcelBudgetCardBadgeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LookAwareWireframeResolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val wireframePacks = listOf(
        LayoutPacks.BRUTALIST,
        LayoutPacks.TERMINAL,
        LayoutPacks.PIP_BOY,
    )

    @Test
    fun accessibleControlsDefaultsLookOverloadsEnforceOpaqueFillsAndWireframeBorders() {
        val palette = Palettes.byKey("ink")

        for (pack in wireframePacks) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            val tinted = AccessibleControlsDefaults.resolveTintedSurfaceColors(
                parentSurface = cs.surfaceContainerLow,
                tintSource = lp.warn,
                blendFraction = 0.14f,
                look = look,
            )
            assertEquals("Pack ${pack.key} tinted surface fill must be opaque", 1f, tinted.containerColor.alpha, 1e-4f)

            val warnBadge = AccessibleControlsDefaults.resolveStatusBadgeColors(
                tone = StatusBadgeTone.WARNING,
                surface = cs.surfaceContainerLow,
                colorScheme = cs,
                linkpointColors = lp,
                look = look,
                blendFraction = 0.22f,
            )
            assertEquals("Pack ${pack.key} status badge fill must be opaque", 1f, warnBadge.containerColor.alpha, 1e-4f)

            val neutralBadge = AccessibleControlsDefaults.resolveStatusBadgeColors(
                tone = StatusBadgeTone.NEUTRAL,
                surface = cs.surfaceContainerLow,
                colorScheme = cs,
                linkpointColors = lp,
                look = look,
            )
            assertEquals("Pack ${pack.key} neutral badge fill must be opaque", 1f, neutralBadge.containerColor.alpha, 1e-4f)

            val statusCard = AccessibleControlsDefaults.resolveStatusCardColors(
                tone = StatusBadgeTone.POSITIVE,
                parentSurface = cs.surfaceContainerHigh,
                colorScheme = cs,
                linkpointColors = lp,
                look = look,
                blendFraction = 0.14f,
            )
            assertEquals("Pack ${pack.key} status card fill must be opaque", 1f, statusCard.containerColor.alpha, 1e-4f)

            val reachedMilestone = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                reached = true,
                isFailed = false,
                colorScheme = cs,
                look = look,
            )
            assertEquals("Pack ${pack.key} reached milestone fill must be opaque", 1f, reachedMilestone.itemBackground.alpha, 1e-4f)

            val unreachedMilestone = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                reached = false,
                isFailed = false,
                colorScheme = cs,
                look = look,
            )
            val expectedUnreachedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                fg = look.wireframeInactiveBorderColor(cs),
                bg1 = cs.surface,
                bg2 = cs.surface.copy(alpha = 1f),
                minRatio = ColorContrast.chromeFloor(look.highContrast),
            )
            assertEquals(
                "Pack ${pack.key} unreached milestone border must derive from wireframeInactiveBorderColor",
                expectedUnreachedBorder,
                unreachedMilestone.borderColor,
            )

            val parcelBadge = resolveParcelBudgetCardBadgeColors(
                severity = ParcelBudgetSeverity.HIGH,
                colorScheme = cs,
                lpColors = lp,
                cardSurface = cs.surfaceContainer,
                look = look,
            )
            assertEquals("Pack ${pack.key} parcel budget badge fill must be opaque", 1f, parcelBadge.containerColor.alpha, 1e-4f)
        }

        val stdCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = false)
        val stdLp = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val stdLook = LookResolver.resolve(LayoutPacks.DEFAULT, stdCs, stdLp)

        val stdBadge = AccessibleControlsDefaults.resolveStatusBadgeColors(
            tone = StatusBadgeTone.WARNING,
            surface = stdCs.surfaceContainerLow,
            colorScheme = stdCs,
            linkpointColors = stdLp,
            look = stdLook,
            blendFraction = 0.22f,
        )
        assertTrue(
            "Standard pack status badge fill must stay translucent (got alpha=${stdBadge.containerColor.alpha})",
            stdBadge.containerColor.alpha < 1f,
        )

        val stdParcelBadge = resolveParcelBudgetCardBadgeColors(
            severity = ParcelBudgetSeverity.HIGH,
            colorScheme = stdCs,
            lpColors = stdLp,
            cardSurface = stdCs.surfaceContainer,
            look = stdLook,
        )
        assertTrue(
            "Standard pack parcel budget badge must stay translucent (got alpha=${stdParcelBadge.containerColor.alpha})",
            stdParcelBadge.containerColor.alpha < 1f,
        )
    }

    @Test
    fun terminalAndPipBoyNeutralStatusBadgesUsePrimaryInactiveBorderColor() {
        val palette = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            assertEquals(cs.primary, look.wireframeInactiveBorderColor(cs))

            val neutralBadge = AccessibleControlsDefaults.resolveStatusBadgeColors(
                tone = StatusBadgeTone.NEUTRAL,
                surface = cs.surface,
                colorScheme = cs,
                linkpointColors = lp,
                look = look,
            )
            val expectedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                fg = cs.primary,
                bg1 = cs.surface.copy(alpha = 1f),
                bg2 = neutralBadge.effectiveBackground,
                minRatio = ColorContrast.chromeFloor(look.highContrast),
            )
            assertEquals(
                "Pack ${pack.key} neutral status badge must use primary wireframe inactive border",
                expectedBorder,
                neutralBadge.borderColor,
            )
            assertEquals(Color.Transparent.alpha, 0f, 1e-4f)
        }
    }
}
