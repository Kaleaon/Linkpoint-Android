package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying that reduced transparency (`glassEnabled = false`) centrally
 * collapses HUD overlay/banner/macro-strip/border alphas in [LookResolver.resolve], makes
 * [hudOverlaySurface] opaque even when callers omit `glassEnabled`, and collapses translucent
 * fills in [resolveThemedSurfaceBackdropPolicy] across all [SurfaceTreatment] modes including
 * `STANDARD` and `BEVEL` while leaving [Color.Transparent] untouched.
 */
class ReducedTransparencyThemeTokensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun lookResolverCollapsesHudOverlayAndBorderAlphasToOpaqueWhenGlassDisabled() {
        val palettes = listOf(
            Palettes.ALL.first { !it.light },
            Palettes.ALL.first { it.light },
        )
        val standardAndBevelPacks = LayoutPacks.ALL.filter { pack ->
            val palette = palettes.first()
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val treatment = LookResolver.resolve(pack, cs, extra).surfaceTreatment
            treatment == SurfaceTreatment.STANDARD || treatment == SurfaceTreatment.BEVEL
        }
        assertTrue("Expected STANDARD and BEVEL layout packs", standardAndBevelPacks.isNotEmpty())

        for (palette in palettes) {
            for (pack in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val reducedLook = LookResolver.resolve(
                    layout = pack,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = false,
                    glassEnabled = false,
                )
                val tag = "${palette.key}/${pack.key}"
                assertEquals("$tag hudOverlaySurfaceAlpha", 1.0f, reducedLook.hudOverlaySurfaceAlpha, 0.0001f)
                assertEquals("$tag hudBannerSurfaceAlpha", 1.0f, reducedLook.hudBannerSurfaceAlpha, 0.0001f)
                assertEquals("$tag hudMacroStripSurfaceAlpha", 1.0f, reducedLook.hudMacroStripSurfaceAlpha, 0.0001f)
                assertEquals("$tag hudOverlayBorderAlpha", 1.0f, reducedLook.hudOverlayBorderAlpha, 0.0001f)
                assertEquals("$tag hudBannerBorderAlpha", 1.0f, reducedLook.hudBannerBorderAlpha, 0.0001f)
            }
        }
    }

    @Test
    fun hudOverlaySurfaceReturnsOpaqueWhenLookResolvedWithGlassDisabledEvenIfCallerOmitsGlassEnabled() {
        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "bevel" to LayoutPacks.WIN95,
            "void" to LayoutPacks.LCARS,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, pack) in modes) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val reducedLook = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                        glassEnabled = false,
                    )
                    val tag = "${palette.key}/$modeName/hc=$highContrast"

                    // Omit glassEnabled at the call site to verify central LookResolver propagation.
                    val defaultFill = cs.hudOverlaySurface(reducedLook)
                    if (defaultFill.alpha < 0.9999f) {
                        failures += "$tag hudOverlaySurface(look) expected alpha 1.0f, got ${defaultFill.alpha}"
                    }
                    val customBaseFill = cs.hudOverlaySurface(reducedLook, cs.surfaceContainerLow)
                    if (customBaseFill.alpha < 0.9999f) {
                        failures += "$tag hudOverlaySurface(look, baseColor) expected alpha 1.0f, got ${customBaseFill.alpha}"
                    }

                    val textFloor = ColorContrast.textFloor(highContrast)
                    val onSurfaceRatio = ColorContrast.contrastRatio(cs.onSurface, defaultFill)
                    if (onSurfaceRatio < textFloor - epsilon) {
                        failures += "$tag onSurface contrast ${"%.2f".format(onSurfaceRatio)}:1 < $textFloor:1"
                    }
                }
            }
        }

        assertTrue(
            "Reduced transparency hudOverlaySurface failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedSurfaceBackdropPolicyCollapsesStandardAndBevelWhenGlassDisabledAndPreservesTransparent() {
        val palette = Palettes.ALL.first { !it.light }
        val pack = LayoutPacks.DEFAULT
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, cs)
        val look = LookResolver.resolve(pack, cs, extra)
        val translucentFill = cs.surfaceContainer.copy(alpha = 0.85f)

        for (treatment in listOf(
            SurfaceTreatment.STANDARD,
            SurfaceTreatment.BEVEL,
            SurfaceTreatment.FROSTED,
            SurfaceTreatment.GLOSS,
            SurfaceTreatment.AQUA_PORCELAIN,
        )) {
            val reducedPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = treatment,
                colorScheme = cs,
                glassEnabled = false,
                resolvedContainerColor = translucentFill,
                defaultBorder = look.cardBorder,
            )
            assertEquals(
                "$treatment with glassEnabled=false must collapse translucent fill to alpha=1.0f",
                1.0f,
                reducedPolicy.surfaceColor.alpha,
                0.0001f,
            )
            assertEquals(
                "$treatment with glassEnabled=false must preserve RGB while collapsing alpha",
                translucentFill.copy(alpha = 1.0f),
                reducedPolicy.surfaceColor,
            )

            val transparentPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = treatment,
                colorScheme = cs,
                glassEnabled = false,
                resolvedContainerColor = Color.Transparent,
                defaultBorder = look.cardBorder,
            )
            assertEquals(
                "$treatment with glassEnabled=false must leave Color.Transparent unchanged",
                Color.Transparent,
                transparentPolicy.surfaceColor,
            )
        }
    }
}
