package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM regression tests verifying that [ThemedStatusBadge], [ThemedStatusCard], and
 * [MasterAudioMuteButton] route through [app.linkpoint.viewer.theme.ResolvedLook.usesWireframeChromePolicy]
 * and [app.linkpoint.viewer.theme.ResolvedLook.wireframeInactiveBorderColor] so
 * [LayoutPacks.TERMINAL] and [LayoutPacks.PIP_BOY] render opaque wireframe fills and
 * primary-hue contrast-safe borders.
 */
class WireframeStatusControlsChromePolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val terminalCrtPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
    private val epsilon = 0.01

    @Test
    fun terminalAndPipBoyStatusBadgeUsesOpaqueFillsAndPrimaryHueNeutralBorders() {
        assertEquals(64, Palettes.ALL.size)

        for (pack in terminalCrtPacks) {
            for (highContrast in listOf(false, true)) {
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        paletteEffects = palette.effects,
                        highContrast = highContrast,
                    )
                    assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
                    assertTrue(look.usesWireframeChromePolicy)
                    assertEquals(cs.primary, look.wireframeInactiveBorderColor(cs))

                    for (tone in StatusBadgeTone.entries) {
                        val colors = resolveThemedStatusBadgeColors(
                            tone = tone,
                            look = look,
                            colorScheme = cs,
                            ok = extra.ok,
                            warn = extra.warn,
                            highContrast = highContrast,
                        )
                        val tag = "${palette.key}/${pack.key}/hc=$highContrast/$tone"

                        assertEquals("$tag: containerColor must be opaque", 1.0f, colors.containerColor.alpha, 0.0001f)
                        assertTrue(
                            "$tag: text contrast must meet >= $textFloor",
                            ColorContrast.contrastRatio(colors.textTint, colors.effectiveBackground) >= textFloor - epsilon,
                        )
                        assertTrue(
                            "$tag: border contrast vs surface must meet >= $chromeFloor",
                            ColorContrast.contrastRatio(colors.borderColor, cs.surface) >= chromeFloor - epsilon,
                        )
                        assertTrue(
                            "$tag: border contrast vs fill must meet >= $chromeFloor",
                            ColorContrast.contrastRatio(colors.borderColor, colors.effectiveBackground) >= chromeFloor - epsilon,
                        )

                        if (tone == StatusBadgeTone.NEUTRAL) {
                            val expectedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                                fg = cs.primary,
                                bg1 = cs.surface.copy(alpha = 1f),
                                bg2 = colors.effectiveBackground,
                                minRatio = chromeFloor,
                            )
                            assertEquals(
                                "$tag: neutral badge border must derive from primary hue",
                                expectedBorder,
                                colors.borderColor,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun terminalAndPipBoyStatusCardUsesOpaqueFillsAndPrimaryHueNeutralBorders() {
        assertEquals(64, Palettes.ALL.size)

        for (pack in terminalCrtPacks) {
            for (highContrast in listOf(false, true)) {
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        paletteEffects = palette.effects,
                        highContrast = highContrast,
                    )

                    for (tone in StatusBadgeTone.entries) {
                        val colors = resolveThemedStatusCardColors(
                            tone = tone,
                            look = look,
                            colorScheme = cs,
                            ok = extra.ok,
                            warn = extra.warn,
                            highContrast = highContrast,
                        )
                        val tag = "${palette.key}/${pack.key}/hc=$highContrast/$tone"

                        assertEquals("$tag: containerColor must be opaque", 1.0f, colors.containerColor.alpha, 0.0001f)
                        assertTrue(
                            "$tag: primary text contrast must meet >= $textFloor",
                            ColorContrast.contrastRatio(colors.primaryTextColor, colors.effectiveBackground) >= textFloor - epsilon,
                        )
                        assertTrue(
                            "$tag: border contrast vs parentSurface must meet >= $chromeFloor",
                            ColorContrast.contrastRatio(colors.borderColor, cs.surfaceContainerHigh) >= chromeFloor - epsilon,
                        )
                        assertTrue(
                            "$tag: border contrast vs fill must meet >= $chromeFloor",
                            ColorContrast.contrastRatio(colors.borderColor, colors.effectiveBackground) >= chromeFloor - epsilon,
                        )

                        if (tone == StatusBadgeTone.NEUTRAL) {
                            val expectedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                                fg = cs.primary,
                                bg1 = cs.surfaceContainerHigh.copy(alpha = 1f),
                                bg2 = colors.effectiveBackground,
                                minRatio = chromeFloor,
                            )
                            assertEquals(
                                "$tag: neutral card border must derive from primary hue",
                                expectedBorder,
                                colors.borderColor,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun terminalAndPipBoyMasterAudioMuteButtonUsesOpaqueFillsAndPrimaryHueBorders() {
        assertEquals(64, Palettes.ALL.size)

        for (pack in terminalCrtPacks) {
            for (highContrast in listOf(false, true)) {
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        paletteEffects = palette.effects,
                        highContrast = highContrast,
                    )

                    for (muted in listOf(false, true)) {
                        for (tonalFloating in listOf(false, true)) {
                            val colors = resolveMasterAudioMuteButtonColors(
                                muted = muted,
                                look = look,
                                colorScheme = cs,
                                tonalFloating = tonalFloating,
                                highContrast = highContrast,
                            )
                            val tag = "${palette.key}/${pack.key}/hc=$highContrast/muted=$muted/floating=$tonalFloating"

                            assertEquals("$tag: containerColor must be opaque", 1.0f, colors.containerColor.alpha, 0.0001f)
                            assertTrue(
                                "$tag: icon contrast must meet >= $textFloor",
                                ColorContrast.contrastRatio(colors.iconTint, colors.effectiveBackground) >= textFloor - epsilon,
                            )
                            assertTrue(
                                "$tag: border contrast vs surface must meet >= $chromeFloor",
                                ColorContrast.contrastRatio(colors.borderColor, cs.surface) >= chromeFloor - epsilon,
                            )
                            if (muted) {
                                assertTrue(
                                    "$tag: muted border contrast vs fill must meet >= $chromeFloor",
                                    ColorContrast.contrastRatio(colors.borderColor, colors.effectiveBackground) >= chromeFloor - epsilon,
                                )
                            }

                            if (tonalFloating) {
                                val darkBackdrop = ColorContrast.compositeOver(colors.containerColor, Color.Black)
                                val lightBackdrop = ColorContrast.compositeOver(colors.containerColor, Color.White)
                                if (muted) {
                                    assertTrue(
                                        "$tag: floating muted border vs dark backdrop must meet >= $chromeFloor",
                                        ColorContrast.contrastRatio(colors.borderColor, darkBackdrop) >= chromeFloor - epsilon,
                                    )
                                    assertTrue(
                                        "$tag: floating muted border vs light backdrop must meet >= $chromeFloor",
                                        ColorContrast.contrastRatio(colors.borderColor, lightBackdrop) >= chromeFloor - epsilon,
                                    )
                                }
                                val expectedBorder = ColorContrast.ensureMinContrastAgainstAll(
                                    fg = cs.primary,
                                    backgrounds = listOf(cs.surface, colors.effectiveBackground, darkBackdrop, lightBackdrop),
                                    minRatio = chromeFloor,
                                )
                                assertEquals(
                                    "$tag: floating border must derive from primary hue",
                                    expectedBorder,
                                    colors.borderColor,
                                )
                            } else {
                                val expectedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                                    fg = cs.primary,
                                    bg1 = cs.surface,
                                    bg2 = colors.effectiveBackground,
                                    minRatio = chromeFloor,
                                )
                                assertEquals(
                                    "$tag: border must derive from primary hue",
                                    expectedBorder,
                                    colors.borderColor,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun standardAndBrutalistProfilesPreserveExistingWireframeBehavior() {
        val palette = Palettes.ALL.first()

        // Brutalist remains opaque with outlineVariant-derived neutral/muted borders
        val brutalistPack = LayoutPacks.BRUTALIST
        val brutalistCs = buildLinkpointColorScheme(palette, brutalistPack, highContrast = false)
        val brutalistExtra = buildLinkpointExtraColors(palette, brutalistPack, brutalistCs, highContrast = false)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistCs, brutalistExtra, palette.effects, highContrast = false)
        val brutalistBadge = resolveThemedStatusBadgeColors(
            tone = StatusBadgeTone.NEUTRAL,
            look = brutalistLook,
            colorScheme = brutalistCs,
            ok = brutalistExtra.ok,
            warn = brutalistExtra.warn,
            highContrast = false,
        )
        val brutalistMute = resolveMasterAudioMuteButtonColors(
            muted = true,
            look = brutalistLook,
            colorScheme = brutalistCs,
            tonalFloating = true,
            highContrast = false,
        )
        assertEquals(1.0f, brutalistBadge.containerColor.alpha, 0.0001f)
        assertEquals(1.0f, brutalistMute.containerColor.alpha, 0.0001f)
        assertEquals(
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = brutalistCs.outlineVariant,
                bg1 = brutalistCs.surface.copy(alpha = 1f),
                bg2 = brutalistBadge.effectiveBackground,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            ),
            brutalistBadge.borderColor,
        )

        // Standard remains translucent in non-HC mode with outlineVariant-derived neutral border
        val standardPack = LayoutPacks.ALL.first { LookResolver.chromeProfileFor(it) == ChromeProfile.STANDARD }
        val standardCs = buildLinkpointColorScheme(palette, standardPack, highContrast = false)
        val standardExtra = buildLinkpointExtraColors(palette, standardPack, standardCs, highContrast = false)
        val standardLook = LookResolver.resolve(standardPack, standardCs, standardExtra, palette.effects, highContrast = false)
        val standardBadge = resolveThemedStatusBadgeColors(
            tone = StatusBadgeTone.NEUTRAL,
            look = standardLook,
            colorScheme = standardCs,
            ok = standardExtra.ok,
            warn = standardExtra.warn,
            highContrast = false,
        )
        val standardMute = resolveMasterAudioMuteButtonColors(
            muted = false,
            look = standardLook,
            colorScheme = standardCs,
            tonalFloating = false,
            highContrast = false,
        )
        assertTrue("Standard badge remains translucent in non-HC mode", standardBadge.containerColor.alpha < 1.0f)
        assertTrue("Standard unmuted button remains translucent in non-HC mode", standardMute.containerColor.alpha < 1.0f)
    }
}
