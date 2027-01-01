package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies [resolveFloaterEffectiveElevation] collapses to `0.dp` (even while dragging)
 * for high-contrast Skeuomorph floaters via [LookResolver.resolve]'s `overlayShadowPolicy`,
 * while standard Skeuomorph keeps its base + drag elevation.
 */
class SkeuomorphHighContrastFloaterElevationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveFloaterEffectiveElevationSuppressesBaseAndDragElevationInHighContrastSkeuomorph() {
        val palette = Palettes.ALL.first { it.light }
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH, scheme)

        val standardLook = LookResolver.resolve(
            layout = LayoutPacks.SKEUOMORPH,
            colorScheme = scheme,
            extra = extra,
            highContrast = false,
        )
        val hcLook = LookResolver.resolve(
            layout = LayoutPacks.SKEUOMORPH,
            colorScheme = scheme,
            extra = extra,
            highContrast = true,
        )

        val standardFloater = standardLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val hcFloater = hcLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val standardDragDelta = ThemedControlStateTokens.resolve(standardLook, scheme, highContrast = false).dragElevationDelta
        val hcDragDelta = ThemedControlStateTokens.resolve(hcLook, scheme, highContrast = true).dragElevationDelta

        val standardDraggingElevation = resolveFloaterEffectiveElevation(
            baseElevation = standardFloater.elevation,
            isDragging = true,
            dragElevationDelta = standardDragDelta,
            shadowPolicy = standardLook.overlayShadowPolicy,
        )
        assertTrue(
            "Standard Skeuomorph dragging floater elevation must exceed base elevation",
            standardDraggingElevation > standardFloater.elevation,
        )

        assertEquals(ShadowPolicy.NONE, hcLook.overlayShadowPolicy)
        assertEquals(0.dp, hcFloater.elevation)
        assertEquals(0.dp, hcDragDelta)
        assertEquals(
            "HC Skeuomorph dragging floater must stay at 0.dp",
            0.dp,
            resolveFloaterEffectiveElevation(
                baseElevation = hcFloater.elevation,
                isDragging = true,
                dragElevationDelta = hcDragDelta,
                shadowPolicy = hcLook.overlayShadowPolicy,
            ),
        )
    }
}
