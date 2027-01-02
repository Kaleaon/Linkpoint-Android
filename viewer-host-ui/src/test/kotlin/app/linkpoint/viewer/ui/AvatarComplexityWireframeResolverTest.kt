package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AvatarComplexityWireframeResolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun avatarComplexityAndNotificationResolversHonorWireframeChromePolicy() {
        val palette = Palettes.byKey("ink")
        val wireframePacks = listOf(
            LayoutPacks.BRUTALIST,
            LayoutPacks.TERMINAL,
            LayoutPacks.PIP_BOY,
        )

        for (pack in wireframePacks) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            val severityColors = resolveAvatarComplexitySeverityColors(
                colorScheme = cs,
                lpColors = lp,
                severity = AvatarComplexitySeverity.NEAR_LIMIT,
                look = look,
                containerSurface = cs.surfaceContainerLow,
            )
            assertEquals("Pack ${pack.key} complexity severity badge must be opaque", 1f, severityColors.badgeContainerColor.alpha, 1e-4f)

            val selfColors = resolveAvatarComplexityColors(
                colorScheme = cs,
                isAboveLimit = true,
                look = look,
            )
            assertEquals("Pack ${pack.key} self complexity badge must be opaque", 1f, selfColors.badgeContainerColor.alpha, 1e-4f)

            val overlayColors = resolveOverlayArcBadgeColors(
                colorScheme = cs,
                lpColors = lp,
                severity = AvatarComplexitySeverity.OVER_LIMIT,
                pillFill = cs.surfaceContainer,
                look = look,
                glassEnabled = true,
            )
            assertEquals("Pack ${pack.key} overlay ARC badge must be opaque", 1f, overlayColors.badgeContainerColor.alpha, 1e-4f)

            val markAllRead = resolveNotificationMarkAllReadButtonColors(cs, look)
            assertEquals("Pack ${pack.key} mark-all-read button must be opaque", 1f, markAllRead.containerColor.alpha, 1e-4f)
        }

        val stdCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = false)
        val stdLp = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val stdLook = LookResolver.resolve(LayoutPacks.DEFAULT, stdCs, stdLp)
        val stdSeverity = resolveAvatarComplexitySeverityColors(
            colorScheme = stdCs,
            lpColors = stdLp,
            severity = AvatarComplexitySeverity.NEAR_LIMIT,
            look = stdLook,
            containerSurface = stdCs.surfaceContainerLow,
        )
        assertTrue("Standard complexity severity badge must stay translucent", stdSeverity.badgeContainerColor.alpha < 1f)
    }
}
