package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.IconButtonColors
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive pure-Kotlin JVM contract tests for [ThemedControlStateTokens] across all
 * 64 [Palettes.ALL] × 21 [LayoutPacks.ALL] (1,344 theme combinations).
 */
class ThemedControlStateTokensTest {

    @Test
    fun stateTokensMeetContrastAndNonTransparentContainerContractsAcrossAll64PalettesAnd21LayoutPacks() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected all 21 canonical layout packs", 21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val tokens = ThemedControlStateTokens.resolve(look, cs)
                val ctx = "${palette.key}/${layout.key}"

                val surfaceOpaque = cs.surface.copy(alpha = 1f)
                val cardSurfaceOpaque = if (look.cardSurface.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, look.cardSurface, look.cardSurface.alpha)
                } else {
                    look.cardSurface.copy(alpha = 1f)
                }
                val dropdownBaseSurface = if (look.panelSurface.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, look.panelSurface, look.panelSurface.alpha)
                } else {
                    look.panelSurface.copy(alpha = 1f)
                }

                // Shared disabled alpha aligns with SkinSwitchIndicator / SkinCheckboxIndicator / SkinRadioIndicator.
                assertEquals("$ctx disabledAlpha", 0.45f, tokens.disabledAlpha, 0.0001f)

                // Error and disabled containers must never fall back to Color.Transparent.
                assertNotEquals("$ctx errorContainerColor must not be transparent", Color.Transparent, tokens.errorContainerColor)
                assertEquals("$ctx errorContainerColor must be opaque", 1f, tokens.errorContainerColor.alpha, 0.0001f)
                assertNotEquals("$ctx disabledContainerColor must not be transparent", Color.Transparent, tokens.disabledContainerColor)
                assertEquals("$ctx disabledContainerColor must be opaque", 1f, tokens.disabledContainerColor.alpha, 0.0001f)

                // Error state WCAG AA contrast targets.
                assertTrue(
                    "$ctx errorTextColor contrast < 4.5",
                    ColorContrast.contrastRatio(tokens.errorTextColor, tokens.errorContainerColor) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$ctx errorPlaceholderColor contrast < 4.5",
                    ColorContrast.contrastRatio(tokens.errorPlaceholderColor, tokens.errorContainerColor) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$ctx errorLabelColor contrast < 4.5",
                    ColorContrast.contrastRatio(tokens.errorLabelColor, tokens.errorContainerColor) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$ctx errorBorderColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.errorBorderColor, tokens.errorContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx errorLeadingIconColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.errorLeadingIconColor, tokens.errorContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx errorTrailingIconColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.errorTrailingIconColor, tokens.errorContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx errorCursorColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.errorCursorColor, tokens.errorContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx errorSupportingTextColor vs surface contrast < 4.5",
                    ColorContrast.contrastRatio(tokens.errorSupportingTextColor, surfaceOpaque) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$ctx errorSupportingTextColor vs cardSurface contrast < 4.5",
                    ColorContrast.contrastRatio(tokens.errorSupportingTextColor, cardSurfaceOpaque) >= ColorContrast.WCAG_AA_TEXT,
                )

                // Disabled state legibility & distinguishable border targets.
                assertTrue(
                    "$ctx disabledTextColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.disabledTextColor, tokens.disabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx disabledPlaceholderColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.disabledPlaceholderColor, tokens.disabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx disabledLabelColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.disabledLabelColor, tokens.disabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx disabledLeadingIconColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.disabledLeadingIconColor, tokens.disabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx disabledTrailingIconColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.disabledTrailingIconColor, tokens.disabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx disabledBorderColor contrast < 2.0",
                    ColorContrast.contrastRatio(tokens.disabledBorderColor, tokens.disabledContainerColor) >= 2.0,
                )
                assertTrue(
                    "$ctx disabledSupportingTextColor vs surface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.disabledSupportingTextColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx disabledSupportingTextColor vs cardSurface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.disabledSupportingTextColor, cardSurfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
                )

                // Dropdown selected & disabled state tokens.
                assertEquals("$ctx dropdownSelectedContainerColor must be opaque", 1f, tokens.dropdownSelectedContainerColor.alpha, 0.0001f)
                assertNotEquals(
                    "$ctx dropdownSelectedContainerColor must differ from panelSurface",
                    dropdownBaseSurface,
                    tokens.dropdownSelectedContainerColor,
                )
                assertTrue(
                    "$ctx dropdownSelectedContainerColor vs panelSurface contrast < 1.15",
                    ColorContrast.contrastRatio(tokens.dropdownSelectedContainerColor, dropdownBaseSurface) >= 1.15,
                )
                assertTrue(
                    "$ctx dropdownSelectedContentColor vs selected container contrast < 4.5",
                    ColorContrast.contrastRatio(tokens.dropdownSelectedContentColor, tokens.dropdownSelectedContainerColor) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$ctx dropdownSelectedIconColor vs selected container contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.dropdownSelectedIconColor, tokens.dropdownSelectedContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx dropdownUnselectedContentColor vs panelSurface contrast < 4.5",
                    ColorContrast.contrastRatio(tokens.dropdownUnselectedContentColor, dropdownBaseSurface) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$ctx dropdownDisabledContentColor vs panelSurface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.dropdownDisabledContentColor, dropdownBaseSurface) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx dropdownSelectedDisabledContentColor vs selected container contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.dropdownSelectedDisabledContentColor, tokens.dropdownSelectedContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )

                // Button disabled tokens across PRIMARY, TONAL, OUTLINED, and TEXT variants.
                assertNotEquals("$ctx buttonPrimaryDisabledContainerColor must not be transparent", Color.Transparent, tokens.buttonPrimaryDisabledContainerColor)
                assertEquals("$ctx buttonPrimaryDisabledContainerColor must be opaque", 1f, tokens.buttonPrimaryDisabledContainerColor.alpha, 0.0001f)
                assertTrue(
                    "$ctx buttonPrimaryDisabledContentColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.buttonPrimaryDisabledContentColor, tokens.buttonPrimaryDisabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )

                assertNotEquals("$ctx buttonTonalDisabledContainerColor must not be transparent", Color.Transparent, tokens.buttonTonalDisabledContainerColor)
                assertEquals("$ctx buttonTonalDisabledContainerColor must be opaque", 1f, tokens.buttonTonalDisabledContainerColor.alpha, 0.0001f)
                assertTrue(
                    "$ctx buttonTonalDisabledContentColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.buttonTonalDisabledContentColor, tokens.buttonTonalDisabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )

                assertEquals("$ctx buttonOutlinedDisabledContainerColor must be transparent", Color.Transparent, tokens.buttonOutlinedDisabledContainerColor)
                assertTrue(
                    "$ctx buttonOutlinedDisabledContentColor vs surface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.buttonOutlinedDisabledContentColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx buttonOutlinedDisabledContentColor vs cardSurface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.buttonOutlinedDisabledContentColor, cardSurfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx buttonOutlinedDisabledBorderColor vs surface contrast < 2.0",
                    ColorContrast.contrastRatio(tokens.buttonOutlinedDisabledBorderColor, surfaceOpaque) >= 2.0,
                )
                assertTrue(
                    "$ctx buttonOutlinedDisabledBorderColor vs cardSurface contrast < 2.0",
                    ColorContrast.contrastRatio(tokens.buttonOutlinedDisabledBorderColor, cardSurfaceOpaque) >= 2.0,
                )

                assertEquals("$ctx buttonTextDisabledContainerColor must be transparent", Color.Transparent, tokens.buttonTextDisabledContainerColor)
                assertTrue(
                    "$ctx buttonTextDisabledContentColor vs surface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.buttonTextDisabledContentColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx buttonTextDisabledContentColor vs cardSurface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.buttonTextDisabledContentColor, cardSurfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
                )

                // Icon button disabled tokens for standard and filled tonal icon buttons.
                assertEquals("$ctx iconButtonDisabledContainerColor must be transparent", Color.Transparent, tokens.iconButtonDisabledContainerColor)
                assertTrue(
                    "$ctx iconButtonDisabledContentColor vs surface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.iconButtonDisabledContentColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx iconButtonDisabledContentColor vs cardSurface contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.iconButtonDisabledContentColor, cardSurfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
                )

                assertNotEquals("$ctx filledTonalIconButtonDisabledContainerColor must not be transparent", Color.Transparent, tokens.filledTonalIconButtonDisabledContainerColor)
                assertEquals("$ctx filledTonalIconButtonDisabledContainerColor must be opaque", 1f, tokens.filledTonalIconButtonDisabledContainerColor.alpha, 0.0001f)
                assertTrue(
                    "$ctx filledTonalIconButtonDisabledContentColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.filledTonalIconButtonDisabledContentColor, tokens.filledTonalIconButtonDisabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )

                // Chip disabled tokens for inactive and selected states.
                assertNotEquals("$ctx chipDisabledContainerColor must not be transparent", Color.Transparent, tokens.chipDisabledContainerColor)
                assertEquals("$ctx chipDisabledContainerColor must be opaque", 1f, tokens.chipDisabledContainerColor.alpha, 0.0001f)
                assertTrue(
                    "$ctx chipDisabledContentColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.chipDisabledContentColor, tokens.chipDisabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx chipDisabledBorderColor contrast < 2.0",
                    ColorContrast.contrastRatio(tokens.chipDisabledBorderColor, tokens.chipDisabledContainerColor) >= 2.0,
                )

                assertNotEquals("$ctx chipDisabledSelectedContainerColor must not be transparent", Color.Transparent, tokens.chipDisabledSelectedContainerColor)
                assertEquals("$ctx chipDisabledSelectedContainerColor must be opaque", 1f, tokens.chipDisabledSelectedContainerColor.alpha, 0.0001f)
                assertTrue(
                    "$ctx chipDisabledSelectedContentColor contrast < 3.0",
                    ColorContrast.contrastRatio(tokens.chipDisabledSelectedContentColor, tokens.chipDisabledSelectedContainerColor) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$ctx chipDisabledSelectedBorderColor contrast < 2.0",
                    ColorContrast.contrastRatio(tokens.chipDisabledSelectedBorderColor, tokens.chipDisabledSelectedContainerColor) >= 2.0,
                )
            }
        }
    }

    @Test
    fun activeInactiveControlTokensAreOpaqueAndMeetWcagAaChromeAcrossAll1344Modes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected all 21 canonical layout packs", 21, LayoutPacks.ALL.size)

        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val tokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)
                val ctx = "${palette.key}/${layout.key}"

                val surfaceOpaque = cs.surface.copy(alpha = 1f)
                val cardContrastOpaque = if (look.cardContrastSurface.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, look.cardContrastSurface, look.cardContrastSurface.alpha)
                } else {
                    look.cardContrastSurface.copy(alpha = 1f)
                }
                val backgrounds = listOf(
                    "surface" to surfaceOpaque,
                    "surfaceContainer" to cs.surfaceContainer.copy(alpha = 1f),
                    "surfaceContainerHigh" to cs.surfaceContainerHigh.copy(alpha = 1f),
                    "cardContrastSurface" to cardContrastOpaque,
                    "background" to cs.background.copy(alpha = 1f),
                    "trackFill" to lp.trackFill.copy(alpha = 1f),
                )
                val activeInactiveTokens = listOf(
                    "switchUncheckedAccentBorderColor" to tokens.switchUncheckedAccentBorderColor,
                    "switchUncheckedLedIndicatorColor" to tokens.switchUncheckedLedIndicatorColor,
                    "switchUncheckedOutlineColor" to tokens.switchUncheckedOutlineColor,
                    "switchUncheckedTrackColor" to tokens.switchUncheckedTrackColor,
                    "radioUnselectedAccentBorderColor" to tokens.radioUnselectedAccentBorderColor,
                    "sliderUnfilledSegmentBorderColor" to tokens.sliderUnfilledSegmentBorderColor,
                )

                for ((tokenName, color) in activeInactiveTokens) {
                    if (color.alpha != 1f) {
                        failures += "$ctx $tokenName must be opaque (alpha=${color.alpha})"
                    }
                    for ((bgName, bg) in backgrounds) {
                        val ratio = ColorContrast.contrastRatio(color, bg)
                        if (ratio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$ctx $tokenName vs $bgName contrast ${"%.2f".format(ratio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Active-inactive control tokens failed WCAG 2.1 SC 1.4.11 (3.0:1) across 1,344 modes:\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun customButtonAndIconButtonColorCalibrationMeetsContrastAndGlossContractsAcrossAll1344Modes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected all 21 canonical layout packs", 21, LayoutPacks.ALL.size)

        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val tokens = ThemedControlStateTokens.resolve(look, cs)
                val ctx = "${palette.key}/${layout.key}"

                val surfaceOpaque = cs.surface.copy(alpha = 1f)
                val cardSurfaceOpaque = if (look.cardSurface.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, look.cardSurface, look.cardSurface.alpha)
                } else {
                    look.cardSurface.copy(alpha = 1f)
                }
                val glossHighlight = if (ColorContrast.relativeLuminance(cs.surface) > 0.35) {
                    cs.surfaceContainerLowest
                } else {
                    cs.onSurface
                }

                // 1. Custom filled PRIMARY button (e.g. destructive error override with M3 disabled defaults)
                val rawDestructivePrimary = ButtonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                    disabledContainerColor = cs.onSurface.copy(alpha = 0.12f),
                    disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
                )
                val calibratedPrimary = calibrateThemedButtonColors(
                    colors = rawDestructivePrimary,
                    variant = ThemedButtonVariant.PRIMARY,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )
                if (calibratedPrimary.containerColor != cs.error) {
                    failures += "$ctx primary enabled containerColor was altered"
                }
                if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                    val base = cs.error.copy(alpha = 1f)
                    val glossed = ColorContrast.aeroGlossCompositedSurface(base, glossHighlight)
                    if (ColorContrast.contrastRatio(calibratedPrimary.contentColor, base) < ColorContrast.WCAG_AA_TEXT ||
                        ColorContrast.contrastRatio(calibratedPrimary.contentColor, glossed) < ColorContrast.WCAG_AA_TEXT
                    ) {
                        failures += "$ctx GLOSS primary custom contentColor failed WCAG_AA_TEXT"
                    }
                } else if (calibratedPrimary.contentColor != cs.onError) {
                    failures += "$ctx non-gloss primary enabled contentColor was altered"
                }
                if (calibratedPrimary.disabledContainerColor.alpha != 1f) {
                    failures += "$ctx primary disabledContainerColor must be opaque"
                }
                if (ColorContrast.contrastRatio(calibratedPrimary.disabledContentColor, calibratedPrimary.disabledContainerColor) < ColorContrast.WCAG_AA_CHROME) {
                    failures += "$ctx primary custom disabled contrast < 3.0"
                }

                // 2. Custom OUTLINED button with M3 disabled default
                val rawOutlined = ButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = cs.error,
                    disabledContainerColor = Color.Transparent,
                    disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
                )
                val calibratedOutlined = calibrateThemedButtonColors(
                    colors = rawOutlined,
                    variant = ThemedButtonVariant.OUTLINED,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )
                if (calibratedOutlined.containerColor != Color.Transparent || calibratedOutlined.contentColor != cs.error) {
                    failures += "$ctx outlined enabled colors were altered"
                }
                if (calibratedOutlined.disabledContainerColor != Color.Transparent) {
                    failures += "$ctx outlined disabledContainerColor must stay transparent"
                }
                if (ColorContrast.contrastRatio(calibratedOutlined.disabledContentColor, surfaceOpaque) < ColorContrast.WCAG_AA_CHROME ||
                    ColorContrast.contrastRatio(calibratedOutlined.disabledContentColor, cardSurfaceOpaque) < ColorContrast.WCAG_AA_CHROME
                ) {
                    failures += "$ctx outlined custom disabled contrast < 3.0"
                }

                // 3. Explicit caller disabled pair that already meets 3.0:1 must be preserved verbatim
                val explicitGoodBg = Color(0xFF202020)
                val explicitGoodFg = Color(0xFFE0E0E0)
                val explicitGoodPrimary = ButtonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                    disabledContainerColor = explicitGoodBg,
                    disabledContentColor = explicitGoodFg,
                )
                val calibratedExplicitGood = calibrateThemedButtonColors(
                    colors = explicitGoodPrimary,
                    variant = ThemedButtonVariant.PRIMARY,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )
                if (calibratedExplicitGood.disabledContainerColor != explicitGoodBg ||
                    calibratedExplicitGood.disabledContentColor != explicitGoodFg
                ) {
                    failures += "$ctx explicit >= 3.0:1 caller disabled colors were not preserved"
                }

                // 4. Explicit caller disabled pair failing 3.0:1 must be recalibrated
                val explicitBadPrimary = ButtonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                    disabledContainerColor = Color(0xFF777777),
                    disabledContentColor = Color(0xFF888888),
                )
                val calibratedExplicitBad = calibrateThemedButtonColors(
                    colors = explicitBadPrimary,
                    variant = ThemedButtonVariant.PRIMARY,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )
                if (ColorContrast.contrastRatio(calibratedExplicitBad.disabledContentColor, calibratedExplicitBad.disabledContainerColor) < ColorContrast.WCAG_AA_CHROME) {
                    failures += "$ctx failing explicit caller disabled colors were not recalibrated to >= 3.0:1"
                }

                // 5. Standard & Filled Tonal custom IconButtonColors with M3 disabled defaults
                val rawIconColors = IconButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = cs.error,
                    disabledContainerColor = Color.Transparent,
                    disabledContentColor = cs.error.copy(alpha = 0.38f),
                )
                val calibratedIcon = calibrateThemedIconButtonColors(
                    colors = rawIconColors,
                    isFilledTonal = false,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )
                if (calibratedIcon.contentColor != cs.error) {
                    failures += "$ctx standard icon enabled contentColor was altered"
                }
                if (ColorContrast.contrastRatio(calibratedIcon.disabledContentColor, surfaceOpaque) < ColorContrast.WCAG_AA_CHROME ||
                    ColorContrast.contrastRatio(calibratedIcon.disabledContentColor, cardSurfaceOpaque) < ColorContrast.WCAG_AA_CHROME
                ) {
                    failures += "$ctx standard icon custom disabled contrast < 3.0"
                }

                val rawTonalIconColors = IconButtonColors(
                    containerColor = cs.errorContainer,
                    contentColor = cs.onErrorContainer,
                    disabledContainerColor = cs.onSurface.copy(alpha = 0.12f),
                    disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
                )
                val calibratedTonalIcon = calibrateThemedIconButtonColors(
                    colors = rawTonalIconColors,
                    isFilledTonal = true,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )
                if (calibratedTonalIcon.containerColor != cs.errorContainer) {
                    failures += "$ctx filled tonal icon enabled containerColor was altered"
                }
                if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                    val base = cs.errorContainer.copy(alpha = 1f)
                    val glossed = ColorContrast.aeroGlossCompositedSurface(base, glossHighlight)
                    if (ColorContrast.contrastRatio(calibratedTonalIcon.contentColor, base) < ColorContrast.WCAG_AA_TEXT ||
                        ColorContrast.contrastRatio(calibratedTonalIcon.contentColor, glossed) < ColorContrast.WCAG_AA_TEXT
                    ) {
                        failures += "$ctx GLOSS filled tonal icon custom contentColor failed WCAG_AA_TEXT"
                    }
                } else if (calibratedTonalIcon.contentColor != cs.onErrorContainer) {
                    failures += "$ctx non-gloss filled tonal icon enabled contentColor was altered"
                }
                if (calibratedTonalIcon.disabledContainerColor.alpha != 1f ||
                    ColorContrast.contrastRatio(calibratedTonalIcon.disabledContentColor, calibratedTonalIcon.disabledContainerColor) < ColorContrast.WCAG_AA_CHROME
                ) {
                    failures += "$ctx filled tonal icon custom disabled contrast < 3.0"
                }
            }
        }

        assertTrue(
            "Custom button/icon button calibration failed across 1,344 modes:\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedSurfaceBackdropPolicyZeroesElevationForTransparentAndGlossShaderContainers() {
        val aeroPalette = Palettes.ALL.first { it.key == "aero" }
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val cs = buildLinkpointColorScheme(aeroPalette, aeroPack)
        val extra = buildLinkpointExtraColors(aeroPalette, aeroPack)
        val look = LookResolver.resolve(aeroPack, cs, extra)

        for (treatment in SurfaceTreatment.entries) {
            for (glassEnabled in listOf(true, false)) {
                val transparentPolicy = resolveThemedSurfaceBackdropPolicy(
                    surfaceTreatment = treatment,
                    colorScheme = cs,
                    glassEnabled = glassEnabled,
                    resolvedContainerColor = Color.Transparent,
                    defaultBorder = look.cardBorder,
                    tonalElevation = 4.dp,
                    shadowElevation = 4.dp,
                )
                assertFalse("$treatment glass=$glassEnabled transparent must not use shader backdrop", transparentPolicy.useShaderBackdrop)
                assertEquals("$treatment glass=$glassEnabled transparent must zero tonalElevation", 0.dp, transparentPolicy.tonalElevation)
                assertEquals("$treatment glass=$glassEnabled transparent must zero shadowElevation", 0.dp, transparentPolicy.shadowElevation)
            }
        }

        // GLOSS container routed through ThemedSurface with surfaceContainerHigh zeroes elevation when glassEnabled=true
        val glossGlassOn = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = SurfaceTreatment.GLOSS,
            colorScheme = cs,
            glassEnabled = true,
            resolvedContainerColor = cs.surfaceContainerHigh,
            defaultBorder = look.cardBorder,
            tonalElevation = 4.dp,
            shadowElevation = look.cardElevation,
        )
        assertTrue("GLOSS with glassEnabled=true must use shader backdrop", glossGlassOn.useShaderBackdrop)
        assertEquals(Color.Transparent, glossGlassOn.surfaceColor)
        assertEquals(0.dp, glossGlassOn.tonalElevation)
        assertEquals(0.dp, glossGlassOn.shadowElevation)

        // GLOSS with glassEnabled=false preserves caller elevation on opaque surfaceContainerHigh
        val glossGlassOff = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = SurfaceTreatment.GLOSS,
            colorScheme = cs,
            glassEnabled = false,
            resolvedContainerColor = cs.surfaceContainerHigh,
            defaultBorder = look.cardBorder,
            tonalElevation = 4.dp,
            shadowElevation = look.cardElevation,
        )
        assertFalse("GLOSS with glassEnabled=false must not use shader backdrop", glossGlassOff.useShaderBackdrop)
        assertEquals(cs.surfaceContainerHigh.copy(alpha = 1f), glossGlassOff.surfaceColor)
        assertEquals(4.dp, glossGlassOff.tonalElevation)
        assertEquals(look.cardElevation, glossGlassOff.shadowElevation)

        // Non-gloss/non-frosted opaque surfaces preserve caller elevation unchanged
        val standardOpaque = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = SurfaceTreatment.STANDARD,
            colorScheme = cs,
            glassEnabled = true,
            resolvedContainerColor = cs.surfaceContainerHigh,
            defaultBorder = look.cardBorder,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
        )
        assertFalse(standardOpaque.useShaderBackdrop)
        assertEquals(3.dp, standardOpaque.tonalElevation)
        assertEquals(6.dp, standardOpaque.shadowElevation)
    }

    @Test
    fun resolveThemedSurfaceBackdropPolicyClampsAquaPorcelainWhenReducedEffectsEnabled() {
        val aquaPalette = Palettes.byKey("aqua_pinstripe")
        val aquaPack = LayoutPacks.MAC_AQUA
        val cs = buildLinkpointColorScheme(aquaPalette, aquaPack)
        val extra = buildLinkpointExtraColors(aquaPalette, aquaPack)
        val look = LookResolver.resolve(aquaPack, cs, extra)

        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, look.surfaceTreatment)
        assertTrue("Expected translucent Mac Aqua panelSurface", look.panelSurface.alpha < 1f)

        val reducedEffectsPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = SurfaceTreatment.AQUA_PORCELAIN,
            colorScheme = cs,
            glassEnabled = false,
            resolvedContainerColor = look.panelSurface,
            defaultBorder = look.panelBorder,
            tonalElevation = 2.dp,
            shadowElevation = 6.dp,
        )
        assertFalse("AQUA_PORCELAIN must not use shader backdrop", reducedEffectsPolicy.useShaderBackdrop)
        assertEquals(
            "AQUA_PORCELAIN must clamp translucent container to alpha=1f when glassEnabled=false",
            look.panelSurface.copy(alpha = 1f),
            reducedEffectsPolicy.surfaceColor,
        )
        assertEquals(1f, reducedEffectsPolicy.surfaceColor.alpha, 0.0001f)
        assertEquals(look.panelBorder, reducedEffectsPolicy.surfaceBorder)
        assertEquals(2.dp, reducedEffectsPolicy.tonalElevation)
        assertEquals(6.dp, reducedEffectsPolicy.shadowElevation)

        val transparentReducedEffectsPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = SurfaceTreatment.AQUA_PORCELAIN,
            colorScheme = cs,
            glassEnabled = false,
            resolvedContainerColor = Color.Transparent,
            defaultBorder = look.panelBorder,
            tonalElevation = 2.dp,
            shadowElevation = 6.dp,
        )
        assertFalse(transparentReducedEffectsPolicy.useShaderBackdrop)
        assertEquals(
            "AQUA_PORCELAIN Color.Transparent container must stay transparent when glassEnabled=false",
            Color.Transparent,
            transparentReducedEffectsPolicy.surfaceColor,
        )
        assertEquals(0.dp, transparentReducedEffectsPolicy.tonalElevation)
        assertEquals(0.dp, transparentReducedEffectsPolicy.shadowElevation)
    }

    @Test
    fun calibrationPreservesDivergentAlphaTintedAndNonFilledDefaultFallbacks() {
        val palette = Palettes.ALL.first()
        val layout = LayoutPacks.ALL.first()
        val cs = buildLinkpointColorScheme(palette, layout)
        val lp = buildLinkpointExtraColors(palette, layout)
        val look = LookResolver.resolve(layout, cs, lp)
        val tokens = ThemedControlStateTokens.resolve(look, cs)

        val surfaceOpaque = cs.surface.copy(alpha = 1f)
        val cardSurfaceOpaque = if (look.cardSurface.alpha < 1f) {
            ColorContrast.blend(surfaceOpaque, look.cardSurface, look.cardSurface.alpha)
        } else {
            look.cardSurface.copy(alpha = 1f)
        }

        // 1. 0.12f alpha-tinted enabled container:
        //    - Icon buttons treat enabledContainer.copy(alpha = 0.12f) as an M3 default and recalibrate
        //      it with stateTokens.disabledAlpha.
        //    - Regular buttons do NOT treat enabledContainer.copy(alpha = 0.12f) as an M3 default, so
        //      an explicit passing disabledContentColor preserves the 0.12f container verbatim, while
        //      an M3 default disabledContentColor composites the 0.12f container over cardSurfaceOpaque.
        val distinctEnabledContainer = Color(0xFF1E40AF)
        val alphaTintedDisabledContainer = distinctEnabledContainer.copy(alpha = 0.12f)
        assertNotEquals(cs.onSurface.copy(alpha = 0.12f), alphaTintedDisabledContainer)

        val effOverCard = ColorContrast.blend(cardSurfaceOpaque, alphaTintedDisabledContainer, 0.12f)
        val effOverSurface = ColorContrast.blend(surfaceOpaque, alphaTintedDisabledContainer, 0.12f)
        val highContrastDisabledContent = ColorContrast.ensureMinContrastAgainstBoth(
            fg = Color.White,
            bg1 = effOverCard,
            bg2 = effOverSurface,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )

        val calibratedButtonAlphaPreserved = calibrateThemedButtonColors(
            colors = ButtonColors(
                containerColor = distinctEnabledContainer,
                contentColor = Color.White,
                disabledContainerColor = alphaTintedDisabledContainer,
                disabledContentColor = highContrastDisabledContent,
            ),
            variant = ThemedButtonVariant.PRIMARY,
            look = look,
            colorScheme = cs,
            stateTokens = tokens,
        )
        assertEquals(
            "Button calibration must preserve explicit 0.12f alpha-tinted container when contrast passes",
            alphaTintedDisabledContainer,
            calibratedButtonAlphaPreserved.disabledContainerColor,
        )
        assertEquals(
            highContrastDisabledContent,
            calibratedButtonAlphaPreserved.disabledContentColor,
        )

        val calibratedIconAlphaRecalibrated = calibrateThemedIconButtonColors(
            colors = IconButtonColors(
                containerColor = distinctEnabledContainer,
                contentColor = Color.White,
                disabledContainerColor = alphaTintedDisabledContainer,
                disabledContentColor = highContrastDisabledContent,
            ),
            isFilledTonal = true,
            look = look,
            colorScheme = cs,
            stateTokens = tokens,
        )
        val expectedIconRecalibratedContainer = ColorContrast.blend(
            cardSurfaceOpaque,
            distinctEnabledContainer,
            tokens.disabledAlpha,
        )
        assertEquals(
            "IconButton calibration must treat enabledContainer.copy(alpha = 0.12f) as M3 default",
            expectedIconRecalibratedContainer,
            calibratedIconAlphaRecalibrated.disabledContainerColor,
        )
        assertTrue(
            ColorContrast.contrastRatio(
                calibratedIconAlphaRecalibrated.disabledContentColor,
                calibratedIconAlphaRecalibrated.disabledContainerColor,
            ) >= ColorContrast.WCAG_AA_CHROME,
        )

        val calibratedButtonAlphaDefaultContent = calibrateThemedButtonColors(
            colors = ButtonColors(
                containerColor = distinctEnabledContainer,
                contentColor = Color.White,
                disabledContainerColor = alphaTintedDisabledContainer,
                disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
            ),
            variant = ThemedButtonVariant.PRIMARY,
            look = look,
            colorScheme = cs,
            stateTokens = tokens,
        )
        assertEquals(
            "Button calibration must composite explicit 0.12f container over card surface rather than disabledAlpha blend",
            effOverCard,
            calibratedButtonAlphaDefaultContent.disabledContainerColor,
        )

        // 2. Non-filled control with M3 filled disabled container default (onSurface @ 0.12f):
        //    - Buttons fall back to Color.Transparent with WCAG_AA_CHROME content against both surfaces.
        //    - Standard IconButtons fall back to stateTokens.iconButtonDisabled* colors.
        //    - Filled Tonal IconButtons fall back to stateTokens.filledTonalIconButtonDisabled* colors.
        val m3DefaultFilledDisabledContainer = cs.onSurface.copy(alpha = 0.12f)
        val m3DefaultDisabledContent = cs.onSurface.copy(alpha = 0.38f)

        val calibratedNonFilledButton = calibrateThemedButtonColors(
            colors = ButtonColors(
                containerColor = Color.Transparent,
                contentColor = cs.primary,
                disabledContainerColor = m3DefaultFilledDisabledContainer,
                disabledContentColor = m3DefaultDisabledContent,
            ),
            variant = ThemedButtonVariant.TEXT,
            look = look,
            colorScheme = cs,
            stateTokens = tokens,
        )
        assertEquals(
            "Non-filled button with M3 default disabled container must fall back to Color.Transparent",
            Color.Transparent,
            calibratedNonFilledButton.disabledContainerColor,
        )
        assertTrue(
            ColorContrast.contrastRatio(calibratedNonFilledButton.disabledContentColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            ColorContrast.contrastRatio(calibratedNonFilledButton.disabledContentColor, cardSurfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
        )

        val calibratedNonFilledStandardIcon = calibrateThemedIconButtonColors(
            colors = IconButtonColors(
                containerColor = Color.Transparent,
                contentColor = cs.primary,
                disabledContainerColor = m3DefaultFilledDisabledContainer,
                disabledContentColor = m3DefaultDisabledContent,
            ),
            isFilledTonal = false,
            look = look,
            colorScheme = cs,
            stateTokens = tokens,
        )
        assertEquals(
            tokens.iconButtonDisabledContainerColor,
            calibratedNonFilledStandardIcon.disabledContainerColor,
        )
        assertEquals(
            tokens.iconButtonDisabledContentColor,
            calibratedNonFilledStandardIcon.disabledContentColor,
        )

        val calibratedNonFilledTonalIcon = calibrateThemedIconButtonColors(
            colors = IconButtonColors(
                containerColor = Color.Transparent,
                contentColor = cs.primary,
                disabledContainerColor = m3DefaultFilledDisabledContainer,
                disabledContentColor = m3DefaultDisabledContent,
            ),
            isFilledTonal = true,
            look = look,
            colorScheme = cs,
            stateTokens = tokens,
        )
        assertEquals(
            tokens.filledTonalIconButtonDisabledContainerColor,
            calibratedNonFilledTonalIcon.disabledContainerColor,
        )
        assertEquals(
            tokens.filledTonalIconButtonDisabledContentColor,
            calibratedNonFilledTonalIcon.disabledContentColor,
        )
    }

    @Test
    fun resolveThemedTabRowStyleHonorsFrostedHostAndMeetsWcagAaAcrossAll64PalettesAnd4FrostedPacks() {
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val lp = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, lp, palette.effects)
                val ctx = "${palette.key}/${pack.key}"

                val nestedStyle = resolveThemedTabRowStyle(
                    look = look,
                    inFrostedHost = true,
                    glassEnabled = true,
                    colorScheme = cs,
                )
                if (pack == LayoutPacks.PSP_XMB) {
                    assertEquals("$ctx SegStyle.TEXT tab row remains transparent", Color.Transparent, nestedStyle.containerColor)
                    assertTrue("$ctx SegStyle.TEXT tab row keeps divider", nestedStyle.showDivider)
                    continue
                }
                val expectedInset = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = look.isLight)
                assertEquals("$ctx nested tab row container must use tonal inset fill", expectedInset, nestedStyle.containerColor)
                assertTrue("$ctx nested tab row must keep divider visible", nestedStyle.showDivider)

                val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
                val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = cs.surfaceContainerHigh,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = look.specularHighlight,
                    isLight = look.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                )
                val nestedEnvelope = hostEnvelope + hostEnvelope.map { ColorContrast.compositeOver(expectedInset, it) }
                for (bg in nestedEnvelope) {
                    assertTrue(
                        "$ctx nested tab contentColor contrast < 4.5",
                        ColorContrast.contrastRatio(nestedStyle.contentColor, bg) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "$ctx nested tab unselectedContentColor contrast < 4.5",
                        ColorContrast.contrastRatio(nestedStyle.unselectedContentColor, bg) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "$ctx nested tab dividerColor contrast < 3.0",
                        ColorContrast.contrastRatio(nestedStyle.dividerColor, bg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // When glass is disabled, nested flag falls back to standalone style.
                val disabledGlassStyle = resolveThemedTabRowStyle(
                    look = look,
                    inFrostedHost = true,
                    glassEnabled = false,
                    colorScheme = cs,
                )
                assertEquals("$ctx disabled glass must match standalone style", resolveThemedTabRowStyle(look), disabledGlassStyle)
            }
        }

        // Non-frosted packs are unaffected by inFrostedHost.
        val samplePalette = Palettes.ALL.first()
        val nonFrostedPacks = listOf(
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.WIN95,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.SWISS,
            LayoutPacks.METRO,
            LayoutPacks.PIP_BOY,
        )
        for (pack in nonFrostedPacks) {
            val cs = buildLinkpointColorScheme(samplePalette, pack)
            val lp = buildLinkpointExtraColors(samplePalette, pack)
            val look = LookResolver.resolve(pack, cs, lp, samplePalette.effects)
            assertEquals(
                "${pack.key} tab row style must be unchanged when inFrostedHost=true",
                resolveThemedTabRowStyle(look),
                resolveThemedTabRowStyle(look, inFrostedHost = true, glassEnabled = true, colorScheme = cs),
            )
        }
    }

    @Test
    fun resolveFrostedSegmentedPillStyleMeetsWcagAaAcrossAll64PalettesAnd4FrostedPacks() {
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val lp = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, lp, palette.effects)
                val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

                for (inFrostedHost in listOf(false, true)) {
                    val ctx = "${palette.key}/${pack.key}/inHost=$inFrostedHost"
                    val pillStyle = resolveFrostedSegmentedPillStyle(
                        look = look,
                        colorScheme = cs,
                        inFrostedHost = inFrostedHost,
                    )
                    assertEquals(
                        "$ctx activeFill must preserve segmented active RGB",
                        look.segActiveContainer.copy(alpha = 1f),
                        pillStyle.activeFill.copy(alpha = 1f),
                    )
                    assertTrue(
                        "$ctx activeFill alpha must be in [LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA, 1f], was ${pillStyle.activeFill.alpha}",
                        pillStyle.activeFill.alpha in ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA..1f,
                    )
                    val trackEnvelope = if (inFrostedHost) {
                        val insetOverlay = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = look.isLight)
                        val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                            baseSurface = cs.surfaceContainerHigh,
                            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                            highlight = look.specularHighlight,
                            isLight = look.isLight,
                            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                            overlayColor = overlayColor,
                            overlayOpacity = overlayOpacity,
                            overlayBlendMode = overlayBlendMode,
                        )
                        hostEnvelope + hostEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) }
                    } else {
                        val standaloneBaseSurface = if (
                            look.segInactiveContainer == Color.Transparent ||
                            look.segInactiveContainer.alpha == 0f
                        ) {
                            cs.surfaceContainerHigh
                        } else {
                            look.segInactiveContainer
                        }
                        ColorContrast.frostedControlCompositeEnvelope(
                            baseSurface = standaloneBaseSurface,
                            alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                            highlight = look.specularHighlight,
                            isLight = look.isLight,
                            refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                            overlayColor = overlayColor,
                            overlayOpacity = overlayOpacity,
                            overlayBlendMode = overlayBlendMode,
                        )
                    }
                    val activePillEnvelope = listOf(look.segActiveContainer.copy(alpha = 1f)) +
                        trackEnvelope.map { ColorContrast.compositeOver(pillStyle.activeFill, it) }

                    for (bg in activePillEnvelope) {
                        assertTrue(
                            "$ctx activeContent contrast < 4.5",
                            ColorContrast.contrastRatio(pillStyle.activeContent, bg) >= ColorContrast.WCAG_AA_TEXT,
                        )
                        assertTrue(
                            "$ctx activeBorder contrast < 3.0",
                            ColorContrast.contrastRatio(pillStyle.activeBorder, bg) >= ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                    for (bg in trackEnvelope) {
                        assertTrue(
                            "$ctx inactiveContent contrast < 4.5",
                            ColorContrast.contrastRatio(pillStyle.inactiveContent, bg) >= ColorContrast.WCAG_AA_TEXT,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun interactiveHoverPressedDraggedTokensMeetWcagAaChromeAcrossAll1344Modes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected all 21 canonical layout packs", 21, LayoutPacks.ALL.size)

        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val tokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)
                val ctx = "${palette.key}/${layout.key}"

                val surfaceOpaque = cs.surface.copy(alpha = 1f)
                val cardSurfaceOpaque = if (look.cardSurface.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, look.cardSurface, look.cardSurface.alpha)
                } else {
                    look.cardSurface.copy(alpha = 1f)
                }
                val panelSurfaceOpaque = if (look.panelSurface.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, look.panelSurface, look.panelSurface.alpha)
                } else {
                    look.panelSurface.copy(alpha = 1f)
                }
                val surfaceContainerOpaque = if (cs.surfaceContainer.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, cs.surfaceContainer, cs.surfaceContainer.alpha)
                } else {
                    cs.surfaceContainer.copy(alpha = 1f)
                }
                val surfaceContainerHighOpaque = if (cs.surfaceContainerHigh.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, cs.surfaceContainerHigh, cs.surfaceContainerHigh.alpha)
                } else {
                    cs.surfaceContainerHigh.copy(alpha = 1f)
                }

                val backgrounds = listOf(
                    "surface" to surfaceOpaque,
                    "cardSurface" to cardSurfaceOpaque,
                    "panelSurface" to panelSurfaceOpaque,
                    "surfaceContainer" to surfaceContainerOpaque,
                    "surfaceContainerHigh" to surfaceContainerHighOpaque,
                )

                val expectedDragElevationDelta = when (look.overlayShadowPolicy) {
                    ShadowPolicy.ELEVATED -> ThemedControlStateTokens.DRAG_ELEVATION_DELTA
                    ShadowPolicy.BEVEL, ShadowPolicy.NONE -> 0.dp
                }
                if (tokens.dragElevationDelta != expectedDragElevationDelta) {
                    failures += "$ctx dragElevationDelta must be $expectedDragElevationDelta for overlayShadowPolicy=${look.overlayShadowPolicy} (got ${tokens.dragElevationDelta})"
                }
                if (tokens.hoveredSurfaceOverlayColor.alpha <= 0f || tokens.hoveredSurfaceOverlayColor.alpha >= 1f) {
                    failures += "$ctx hoveredSurfaceOverlayColor alpha must be in (0, 1)"
                }
                if (tokens.pressedSurfaceOverlayColor.alpha <= tokens.hoveredSurfaceOverlayColor.alpha) {
                    failures += "$ctx pressedSurfaceOverlayColor alpha must exceed hoveredSurfaceOverlayColor alpha"
                }
                if (tokens.draggedSurfaceOverlayColor.alpha <= tokens.pressedSurfaceOverlayColor.alpha) {
                    failures += "$ctx draggedSurfaceOverlayColor alpha must exceed pressedSurfaceOverlayColor alpha"
                }

                val borderTokens = listOf(
                    "hoveredBorderColor" to tokens.hoveredBorderColor,
                    "pressedBorderColor" to tokens.pressedBorderColor,
                    "draggedBorderColor" to tokens.draggedBorderColor,
                )
                for ((tokenName, color) in borderTokens) {
                    if (color.alpha != 1f) {
                        failures += "$ctx $tokenName must be opaque (alpha=${color.alpha})"
                    }
                    for ((bgName, bg) in backgrounds) {
                        val ratio = ColorContrast.contrastRatio(color, bg)
                        if (ratio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$ctx $tokenName vs $bgName contrast ${"%.2f".format(ratio)}:1 < 3.0:1"
                        }
                    }
                }

                val overlayTokens = listOf(
                    "hoveredSurfaceOverlayColor" to tokens.hoveredSurfaceOverlayColor,
                    "pressedSurfaceOverlayColor" to tokens.pressedSurfaceOverlayColor,
                    "draggedSurfaceOverlayColor" to tokens.draggedSurfaceOverlayColor,
                )
                for ((tokenName, overlay) in overlayTokens) {
                    val opaqueTint = overlay.copy(alpha = 1f)
                    for ((bgName, bg) in backgrounds) {
                        val ratio = ColorContrast.contrastRatio(opaqueTint, bg)
                        if (ratio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$ctx $tokenName tint vs $bgName contrast ${"%.2f".format(ratio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Interactive hover/pressed/dragged tokens failed WCAG AA chrome checks across 1,344 modes:\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveInteractiveStateVisualsRespectsPrecedenceAndKeepsDisabledControlsInert() {
        val palette = Palettes.ALL.first()
        val layout = LayoutPacks.ALL.first()
        val cs = buildLinkpointColorScheme(palette, layout)
        val lp = buildLinkpointExtraColors(palette, layout)
        val look = LookResolver.resolve(layout, cs, lp)
        val tokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)

        val idle = resolveInteractiveStateVisuals(tokens = tokens, enabled = true)
        assertFalse(idle.isInteractiveActive)
        assertEquals(Color.Transparent, idle.overlayColor)
        assertNull(idle.borderColor)

        val hovered = resolveInteractiveStateVisuals(tokens = tokens, enabled = true, hovered = true)
        assertTrue(hovered.isInteractiveActive)
        assertEquals(tokens.hoveredSurfaceOverlayColor, hovered.overlayColor)
        assertEquals(tokens.hoveredBorderColor, hovered.borderColor)

        val pressed = resolveInteractiveStateVisuals(
            tokens = tokens,
            enabled = true,
            hovered = true,
            pressed = true,
        )
        assertTrue(pressed.isInteractiveActive)
        assertEquals(tokens.pressedSurfaceOverlayColor, pressed.overlayColor)
        assertEquals(tokens.pressedBorderColor, pressed.borderColor)

        val dragged = resolveInteractiveStateVisuals(
            tokens = tokens,
            enabled = true,
            hovered = true,
            pressed = true,
            dragged = true,
        )
        assertTrue(dragged.isInteractiveActive)
        assertEquals(tokens.draggedSurfaceOverlayColor, dragged.overlayColor)
        assertEquals(tokens.draggedBorderColor, dragged.borderColor)

        val disabledAllActive = resolveInteractiveStateVisuals(
            tokens = tokens,
            enabled = false,
            hovered = true,
            pressed = true,
            dragged = true,
        )
        assertFalse(disabledAllActive.isInteractiveActive)
        assertEquals(Color.Transparent, disabledAllActive.overlayColor)
        assertNull(disabledAllActive.borderColor)
    }

    @Test
    fun shouldDrawInteractiveBorderForTabStyleDisablesBoxBordersOnTextPivotAndBevelPacks() {
        assertEquals("Expected all 21 canonical layout packs", 21, LayoutPacks.ALL.size)
        val palette = Palettes.ALL.first()
        val expectedBorderlessTextPacks = setOf(
            LayoutPacks.PRESS.key,
            LayoutPacks.SWISS.key,
            LayoutPacks.BRUTALIST.key,
            LayoutPacks.RULE_RAIL.key,
            LayoutPacks.PSP_XMB.key,
        )
        val expectedPivotPacks = setOf(LayoutPacks.METRO.key)

        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp, palette.effects)
            val isRetroBevel = look.usesRetroBevelChrome()
            val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
            val drawBorder = shouldDrawInteractiveBorderForTabStyle(
                segStyle = look.look.seg,
                isRetroBevel = isRetroBevel,
                isSkeuomorphBevel = isSkeuomorphBevel,
            )

            val shouldBeBorderless = look.look.seg == SegStyle.TEXT ||
                look.look.seg == SegStyle.PIVOT ||
                isRetroBevel ||
                isSkeuomorphBevel

            assertEquals(
                "${pack.key} (seg=${look.look.seg}, retro=$isRetroBevel, skeuo=$isSkeuomorphBevel) drawBorder mismatch",
                !shouldBeBorderless,
                drawBorder,
            )

            if (pack.key in expectedBorderlessTextPacks) {
                assertEquals("${pack.key} must use SegStyle.TEXT", SegStyle.TEXT, look.look.seg)
                assertFalse("${pack.key} must disable 4-sided interactive hover borders", drawBorder)
            }
            if (pack.key in expectedPivotPacks) {
                assertEquals("${pack.key} must use SegStyle.PIVOT", SegStyle.PIVOT, look.look.seg)
                assertFalse("${pack.key} must disable 4-sided interactive hover borders", drawBorder)
            }
        }
    }

    @Test
    fun pressHairlineChipTabTokensUseRectangleShapeAndFillOnlyHoverOverlayStaysInertWhenIdleOrDisabled() {
        val hairlinePacks = LayoutPacks.ALL.filter { !it.look.chips }
        assertTrue("Expected Press to be in !chipsEnabled packs", hairlinePacks.contains(LayoutPacks.PRESS))

        for (palette in Palettes.ALL) {
            for (pack in hairlinePacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val lp = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, lp, palette.effects)
                val stateTokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)
                val ctx = "${palette.key}/${pack.key}"

                for (selected in listOf(true, false, null)) {
                    for (enabled in listOf(true, false)) {
                        val hairlineTokens = resolveHairlineChipTabTokens(
                            selected = selected,
                            enabled = enabled,
                            look = look,
                            colorScheme = cs,
                            stateTokens = stateTokens,
                        )
                        assertEquals(
                            "$ctx selected=$selected enabled=$enabled hairline shape must be RectangleShape",
                            RectangleShape,
                            hairlineTokens.shape,
                        )
                    }
                }
            }
        }

        val pressCs = buildLinkpointColorScheme(Palettes.ALL.first(), LayoutPacks.PRESS)
        val pressLp = buildLinkpointExtraColors(Palettes.ALL.first(), LayoutPacks.PRESS)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, pressCs, pressLp)
        val pressTokens = ThemedControlStateTokens.resolve(pressLook, pressCs, pressLp.trackFill)

        val baseModifier = Modifier
        assertSame(
            "Idle overlay must return base modifier unchanged",
            baseModifier,
            baseModifier.themedInteractiveStateOverlay(
                tokens = pressTokens,
                shape = RectangleShape,
                enabled = true,
                hovered = false,
                pressed = false,
                drawBorder = false,
            ),
        )
        assertSame(
            "Disabled overlay must return base modifier unchanged even when hovered/pressed",
            baseModifier,
            baseModifier.themedInteractiveStateOverlay(
                tokens = pressTokens,
                shape = RectangleShape,
                enabled = false,
                hovered = true,
                pressed = true,
                drawBorder = false,
            ),
        )
        assertNotEquals(
            "Enabled hovered fill-only overlay with drawBorder=false must attach draw modifier",
            baseModifier,
            baseModifier.themedInteractiveStateOverlay(
                tokens = pressTokens,
                shape = RectangleShape,
                enabled = true,
                hovered = true,
                drawBorder = false,
            ),
        )
    }

    @Test
    fun dragElevationDeltaRespectsShadowPolicyForBevelFlatAndElevatedPacks() {
        val palette = Palettes.ALL.first()

        for (bevelPack in listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95)) {
            val cs = buildLinkpointColorScheme(palette, bevelPack)
            val lp = buildLinkpointExtraColors(palette, bevelPack)
            val look = LookResolver.resolve(bevelPack, cs, lp)
            val tokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)
            assertEquals("Expected ${bevelPack.key} to use ShadowPolicy.BEVEL", ShadowPolicy.BEVEL, look.overlayShadowPolicy)
            assertEquals("Expected ${bevelPack.key} dragElevationDelta to be 0.dp", 0.dp, tokens.dragElevationDelta)
        }

        val nonePacks = LayoutPacks.ALL.filter { LookResolver.overlayShadowPolicyFor(it) == ShadowPolicy.NONE }
        assertTrue("Expected at least one ShadowPolicy.NONE layout pack", nonePacks.isNotEmpty())
        for (nonePack in nonePacks) {
            val cs = buildLinkpointColorScheme(palette, nonePack)
            val lp = buildLinkpointExtraColors(palette, nonePack)
            val look = LookResolver.resolve(nonePack, cs, lp)
            val tokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)
            assertEquals("Expected ${nonePack.key} dragElevationDelta to be 0.dp", 0.dp, tokens.dragElevationDelta)
        }

        val elevatedCs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val elevatedLp = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE)
        val elevatedLook = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, elevatedCs, elevatedLp)
        val elevatedTokens = ThemedControlStateTokens.resolve(elevatedLook, elevatedCs, elevatedLp.trackFill)
        assertEquals(ShadowPolicy.ELEVATED, elevatedLook.overlayShadowPolicy)
        assertEquals(ThemedControlStateTokens.DRAG_ELEVATION_DELTA, elevatedTokens.dragElevationDelta)
    }

    @Test
    fun frostedControlStateTokensMeetWcagAaAcrossAll64PalettesInStandardAndHighContrastModes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )

        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val lp = buildLinkpointExtraColors(palette, pack, cs)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = lp,
                        paletteEffects = palette.effects,
                        paletteDesktopAdaptation = palette.desktopAdaptation,
                        highContrast = highContrast,
                    )
                    val ctx = "${palette.key}/${pack.key}/hc=$highContrast"

                    // Default resolve (frostedBackdrop = false) must match explicit frostedBackdrop = false verbatim.
                    val opaqueDefault = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = highContrast,
                    )
                    val opaqueExplicit = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = highContrast,
                        frostedBackdrop = false,
                        isLight = lp.isLight,
                        specularHighlight = lp.specularHighlight,
                    )
                    assertEquals("$ctx frostedBackdrop=false must preserve opaque tokens", opaqueDefault, opaqueExplicit)

                    val frostedTokens = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = highContrast,
                        frostedBackdrop = true,
                        isLight = lp.isLight,
                        specularHighlight = lp.specularHighlight,
                    )

                    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
                    val envelope = ColorContrast.frostedControlCompositeEnvelope(
                        baseSurface = look.cardContrastSurface,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        highlight = lp.specularHighlight,
                        isLight = lp.isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                        minTextContrast = ColorContrast.textFloor(highContrast),
                    )

                    val textFloor = ColorContrast.textFloor(highContrast)
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val errorFloor = ColorContrast.WCAG_AA_TEXT
                    val disabledContentFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
                    val disabledBorderFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else 2.0

                    val checkedTokens = listOf(
                        Triple("errorSupportingTextColor", frostedTokens.errorSupportingTextColor, errorFloor),
                        Triple("disabledSupportingTextColor", frostedTokens.disabledSupportingTextColor, disabledContentFloor),
                        Triple("dropdownUnselectedContentColor", frostedTokens.dropdownUnselectedContentColor, textFloor),
                        Triple("dropdownDisabledContentColor", frostedTokens.dropdownDisabledContentColor, disabledContentFloor),
                        Triple("buttonOutlinedDisabledContentColor", frostedTokens.buttonOutlinedDisabledContentColor, disabledContentFloor),
                        Triple("buttonOutlinedDisabledBorderColor", frostedTokens.buttonOutlinedDisabledBorderColor, disabledBorderFloor),
                        Triple("buttonTextDisabledContentColor", frostedTokens.buttonTextDisabledContentColor, disabledContentFloor),
                        Triple("iconButtonDisabledContentColor", frostedTokens.iconButtonDisabledContentColor, disabledContentFloor),
                        Triple("destructiveDisabledContentColor", frostedTokens.destructiveDisabledContentColor, disabledContentFloor),
                        Triple("destructiveDisabledBorderColor", frostedTokens.destructiveDisabledBorderColor, disabledBorderFloor),
                        Triple("listRowDisabledTitleColor", frostedTokens.listRowDisabledTitleColor, disabledContentFloor),
                        Triple("listRowDisabledIconColor", frostedTokens.listRowDisabledIconColor, disabledContentFloor),
                        Triple("switchUncheckedAccentBorderColor", frostedTokens.switchUncheckedAccentBorderColor, chromeFloor),
                        Triple("switchUncheckedLedIndicatorColor", frostedTokens.switchUncheckedLedIndicatorColor, chromeFloor),
                        Triple("switchUncheckedOutlineColor", frostedTokens.switchUncheckedOutlineColor, chromeFloor),
                        Triple("switchUncheckedTrackColor", frostedTokens.switchUncheckedTrackColor, chromeFloor),
                        Triple("radioUnselectedAccentBorderColor", frostedTokens.radioUnselectedAccentBorderColor, chromeFloor),
                        Triple("sliderUnfilledSegmentBorderColor", frostedTokens.sliderUnfilledSegmentBorderColor, chromeFloor),
                        Triple("hoveredBorderColor", frostedTokens.hoveredBorderColor, chromeFloor),
                        Triple("pressedBorderColor", frostedTokens.pressedBorderColor, chromeFloor),
                        Triple("draggedBorderColor", frostedTokens.draggedBorderColor, chromeFloor),
                    )

                    for ((tokenName, color, minRatio) in checkedTokens) {
                        for ((idx, bg) in envelope.withIndex()) {
                            val ratio = ColorContrast.contrastRatio(color, bg)
                            if (ratio < minRatio) {
                                failures += "$ctx $tokenName vs envelope[$idx] contrast ${"%.2f".format(ratio)}:1 < $minRatio:1"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Frosted control state tokens failed contrast checks across 64 palettes:\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frostedInsetBordersMeetChromeContrastAcrossAll64PalettesInStandardAndHighContrast() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val frostedPacks = LayoutPacks.ALL.filter { LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED }
        assertTrue("Expected at least one frosted layout pack", frostedPacks.isNotEmpty())

        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val lp = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = lp,
                        paletteEffects = palette.effects,
                        paletteDesktopAdaptation = palette.desktopAdaptation,
                        highContrast = highContrast,
                    )
                    val ctx = "${palette.key}/${pack.key}/hc=$highContrast"
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

                    // 1. resolveFrostedInsetBorder & ThemedSegmentedSubViewBar nested caller
                    val insetBorder = resolveFrostedInsetBorder(look = look, colorScheme = cs)
                    val segmentedBorder = resolveSegmentedSubViewBarContainerBorder(
                        look = look,
                        colorScheme = cs,
                        nestedInFrostedHost = true,
                    )
                    if (insetBorder.width != 1.dp) {
                        failures += "$ctx resolveFrostedInsetBorder width ${insetBorder.width} != 1.dp"
                    }
                    if (segmentedBorder != insetBorder) {
                        failures += "$ctx segmented bar nested border diverged from resolveFrostedInsetBorder"
                    }
                    val insetBorderColor = (insetBorder.brush as? SolidColor)?.value
                    if (insetBorderColor == null) {
                        failures += "$ctx resolveFrostedInsetBorder brush is not SolidColor"
                    } else {
                        val insetFill = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = look.isLight)
                        val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                            baseSurface = look.cardContrastSurface,
                            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                            highlight = look.specularHighlight,
                            isLight = look.isLight,
                            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                            overlayColor = overlayColor,
                            overlayOpacity = overlayOpacity,
                            overlayBlendMode = overlayBlendMode,
                            minTextContrast = textFloor,
                        )
                        val insetEnvelope = hostEnvelope.map { bg -> ColorContrast.compositeOver(insetFill, bg) }
                        for ((idx, bg) in (hostEnvelope + insetEnvelope).withIndex()) {
                            val effectiveBorder = ColorContrast.compositeOver(insetBorderColor, bg)
                            val ratio = ColorContrast.contrastRatio(effectiveBorder, bg)
                            if (ratio < chromeFloor - 0.01) {
                                failures += "$ctx resolveFrostedInsetBorder vs env[$idx] contrast ${"%.2f".format(ratio)}:1 < $chromeFloor:1"
                            }
                        }
                    }

                    // 2. Nested ThemedSurface / ThemedCard backdrop policy border
                    val policy = resolveThemedSurfaceBackdropPolicy(
                        surfaceTreatment = SurfaceTreatment.FROSTED,
                        colorScheme = cs,
                        glassEnabled = true,
                        resolvedContainerColor = look.cardSurface,
                        defaultBorder = look.cardBorder,
                        useDefaultBorder = true,
                        inFrostedHost = true,
                        highContrast = highContrast,
                        minTextContrast = textFloor,
                        minChromeContrast = chromeFloor,
                        chromeProfile = look.chromeProfile,
                    )
                    val policyBorder = policy.surfaceBorder
                    if (policyBorder == null) {
                        failures += "$ctx nested resolveThemedSurfaceBackdropPolicy returned null surfaceBorder"
                    } else {
                        if (policyBorder.width != 1.dp) {
                            failures += "$ctx nested policy surfaceBorder width ${policyBorder.width} != 1.dp"
                        }
                        val policyBorderColor = (policyBorder.brush as? SolidColor)?.value
                        if (policyBorderColor == null) {
                            failures += "$ctx nested policy surfaceBorder brush is not SolidColor"
                        } else {
                            val contrastRef = look.cardSurface.copy(alpha = 1f)
                            val isLightBackdrop = ColorContrast.relativeLuminance(contrastRef) >= 0.35
                            val highlight = ColorContrast.defaultLiquidGlassHighlight(cs.onSurface, isLightBackdrop)
                            val insetFill = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = isLightBackdrop)
                            val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                                baseSurface = contrastRef,
                                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                                highlight = highlight,
                                isLight = isLightBackdrop,
                                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                                minTextContrast = textFloor,
                            )
                            val insetEnvelope = hostEnvelope.map { bg -> ColorContrast.compositeOver(insetFill, bg) }
                            for ((idx, bg) in (hostEnvelope + insetEnvelope).withIndex()) {
                                val effectiveBorder = ColorContrast.compositeOver(policyBorderColor, bg)
                                val ratio = ColorContrast.contrastRatio(effectiveBorder, bg)
                                if (ratio < chromeFloor - 0.01) {
                                    failures += "$ctx nested policy surfaceBorder vs env[$idx] contrast ${"%.2f".format(ratio)}:1 < $chromeFloor:1"
                                }
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Frosted nested inset borders failed contrast checks across 64 palettes:\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun hudChipResolversMeetStandardAndHighContrastContractsAcrossAll64PalettesAnd21LayoutPacks() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected all 21 canonical layout packs", 21, LayoutPacks.ALL.size)

        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val enabledTextFloor = if (highContrast) {
                ThemedControlStateTokens.HIGH_CONTRAST_TEXT_FLOOR
            } else {
                ColorContrast.WCAG_AA_TEXT
            }
            val enabledBorderFloor = if (highContrast) {
                ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
            } else {
                ColorContrast.WCAG_AA_CHROME
            }
            val disabledTextFloor = if (highContrast) {
                ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
            } else {
                ColorContrast.WCAG_AA_CHROME
            }
            val disabledBorderFloor = if (highContrast) {
                ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
            } else {
                ThemedControlStateTokens.DISABLED_BORDER_MIN_CONTRAST
            }

            for (palette in Palettes.ALL) {
                for (layout in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                    val lp = buildLinkpointExtraColors(palette, layout, cs)
                    val look = LookResolver.resolve(layout, cs, lp, palette.effects, highContrast = highContrast)
                    val stateTokens = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = highContrast,
                    )
                    val ctx = "${palette.key}/${layout.key}/hc=$highContrast"

                    // Disabled frosted alpha must retain at least look.hudOverlaySurfaceAlpha instead of 0.2812f.
                    val enabledFrostedAlpha = hudChipFrostedGlassAlpha(
                        enabled = true,
                        hudOverlaySurfaceAlpha = look.hudOverlaySurfaceAlpha,
                    )
                    val disabledFrostedAlpha = hudChipFrostedGlassAlpha(
                        enabled = false,
                        hudOverlaySurfaceAlpha = look.hudOverlaySurfaceAlpha,
                    )
                    if (enabledFrostedAlpha < 0.70f) {
                        failures += "$ctx enabled frosted alpha $enabledFrostedAlpha < 0.70"
                    }
                    val expectedMinFrostedAlpha = look.hudOverlaySurfaceAlpha.coerceAtLeast(HUD_OVERLAY_SURFACE_ALPHA)
                    if (disabledFrostedAlpha < expectedMinFrostedAlpha) {
                        failures += "$ctx disabled frosted alpha $disabledFrostedAlpha < $expectedMinFrostedAlpha"
                    }

                    for (active in listOf(false, true)) {
                        val (fg, baseBg) = hudChipColors(
                            active = active,
                            accent = cs.primary,
                            navChrome = layout.navChrome,
                            colorScheme = cs,
                            extra = lp,
                            highContrast = highContrast,
                        )
                        val textRatio = ColorContrast.contrastRatio(fg, baseBg)
                        if (textRatio < enabledTextFloor) {
                            failures += "$ctx active=$active hudChipColors contrast ${"%.2f".format(textRatio)}:1 < $enabledTextFloor"
                        }

                        if (active) {
                            val activeBorder = hudChipActiveBorderColor(
                                accent = cs.primary,
                                navChrome = layout.navChrome,
                                colorScheme = cs,
                                extra = lp,
                                highContrast = highContrast,
                            )
                            val activeBorderRatio = ColorContrast.contrastRatio(activeBorder, baseBg)
                            if (activeBorderRatio < enabledBorderFloor) {
                                failures += "$ctx hudChipActiveBorderColor contrast ${"%.2f".format(activeBorderRatio)}:1 < $enabledBorderFloor"
                            }
                        }

                        if (highContrast) {
                            val borderColors = hudChipBorderColors(
                                active = active,
                                accent = cs.primary,
                                navChrome = layout.navChrome,
                                colorScheme = cs,
                                extra = lp,
                                highContrast = true,
                            )
                            val separator = borderColors.separatorColor
                            if (separator != null) {
                                val sepVsBg = ColorContrast.contrastRatio(separator, baseBg)
                                val outerVsBackdrop = ColorContrast.contrastRatio(borderColors.borderColor, cs.background)
                                val outerVsSep = ColorContrast.contrastRatio(borderColors.borderColor, separator)
                                if (sepVsBg < enabledBorderFloor) {
                                    failures += "$ctx active=$active hudChipBorderColors separator vs baseBg ${"%.2f".format(sepVsBg)}:1 < $enabledBorderFloor"
                                }
                                if (outerVsBackdrop < enabledBorderFloor) {
                                    failures += "$ctx active=$active hudChipBorderColors outer vs backdrop ${"%.2f".format(outerVsBackdrop)}:1 < $enabledBorderFloor"
                                }
                                if (outerVsSep < enabledBorderFloor) {
                                    failures += "$ctx active=$active hudChipBorderColors outer vs separator ${"%.2f".format(outerVsSep)}:1 < $enabledBorderFloor"
                                }
                            } else {
                                val borderRatio = ColorContrast.contrastRatio(borderColors.borderColor, baseBg)
                                if (borderRatio < enabledBorderFloor) {
                                    failures += "$ctx active=$active hudChipBorderColor contrast ${"%.2f".format(borderRatio)}:1 < $enabledBorderFloor"
                                }
                            }
                        }

                        val disabledBg = hudChipBackgroundColor(
                            pack = layout,
                            isActive = active,
                            enabled = false,
                            activeBaseBg = baseBg,
                            resolvedLook = look,
                            colorScheme = cs,
                            highContrast = highContrast,
                            stateTokens = stateTokens,
                        )
                        val usesShader = hudChipUsesShaderBackdrop(pack = layout, isActive = active)
                        if (usesShader) {
                            if (disabledBg != Color.Transparent) {
                                failures += "$ctx active=$active shader-backed disabledBg should be Transparent"
                            }
                        } else {
                            if (disabledBg != stateTokens.hudDisabledContainerColor) {
                                failures += "$ctx active=$active disabledBg must route through stateTokens.hudDisabledContainerColor"
                            }
                            if (disabledBg.alpha < expectedMinFrostedAlpha - 0.005f) {
                                failures += "$ctx active=$active disabledBg alpha ${disabledBg.alpha} < $expectedMinFrostedAlpha"
                            }
                            val opaqueDisabledBg = disabledBg.copy(alpha = 1f)
                            val disabledTextRatio = ColorContrast.contrastRatio(stateTokens.hudDisabledContentColor, opaqueDisabledBg)
                            if (disabledTextRatio < disabledTextFloor) {
                                failures += "$ctx active=$active hudDisabledContentColor contrast ${"%.2f".format(disabledTextRatio)}:1 < $disabledTextFloor"
                            }
                            val disabledBorderRatio = ColorContrast.contrastRatio(stateTokens.hudDisabledBorderColor, opaqueDisabledBg)
                            if (disabledBorderRatio < disabledBorderFloor) {
                                failures += "$ctx active=$active hudDisabledBorderColor contrast ${"%.2f".format(disabledBorderRatio)}:1 < $disabledBorderFloor"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "HUD chip resolver contrast/backdrop contracts failed:\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedClickableSurfaceColorsMeetsStandardAndHighContrastContractsAcrossAll64PalettesAnd21LayoutPacks() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected all 21 canonical layout packs", 21, LayoutPacks.ALL.size)

        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val expectedAlpha = if (highContrast) {
                ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
            } else {
                ThemedControlStateTokens.DISABLED_ALPHA
            }
            val disabledContentFloor = if (highContrast) {
                ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
            } else {
                ColorContrast.WCAG_AA_CHROME
            }
            val disabledBorderFloor = if (highContrast) {
                ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
            } else {
                ThemedControlStateTokens.DISABLED_BORDER_MIN_CONTRAST
            }

            for (palette in Palettes.ALL) {
                for (layout in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                    val lp = buildLinkpointExtraColors(palette, layout, cs)
                    val look = LookResolver.resolve(layout, cs, lp, palette.effects, highContrast = highContrast)
                    val ctx = "${palette.key}/${layout.key}/hc=$highContrast"
                    val surfaceOpaque = cs.surface.copy(alpha = 1f)
                    val border = BorderStroke(1.dp, cs.outlineVariant)

                    val enabledColors = resolveThemedClickableSurfaceColors(
                        enabled = true,
                        color = look.cardSurface,
                        contentColor = cs.onSurface,
                        border = border,
                        highContrast = highContrast,
                        surfaceColor = cs.surface,
                    )
                    if (enabledColors.containerColor != look.cardSurface ||
                        enabledColors.contentColor != cs.onSurface ||
                        enabledColors.border != border
                    ) {
                        failures += "$ctx enabled surface colors must remain unchanged"
                    }

                    val disabledColors = resolveThemedClickableSurfaceColors(
                        enabled = false,
                        color = look.cardSurface,
                        contentColor = cs.onSurface,
                        border = border,
                        highContrast = highContrast,
                        surfaceColor = cs.surface,
                    )
                    val effectiveDisabledBg = if (look.cardSurface == Color.Transparent) {
                        if (disabledColors.containerColor != Color.Transparent) {
                            failures += "$ctx transparent cardSurface disabled container must remain Transparent"
                        }
                        surfaceOpaque
                    } else {
                        val baseOpaque = if (look.cardSurface.alpha < 1f) {
                            ColorContrast.blend(surfaceOpaque, look.cardSurface, look.cardSurface.alpha)
                        } else {
                            look.cardSurface.copy(alpha = 1f)
                        }
                        val expectedDisabledContainer = ColorContrast.blend(surfaceOpaque, baseOpaque, expectedAlpha)
                        if (disabledColors.containerColor != expectedDisabledContainer) {
                            failures += "$ctx disabled container must blend with $expectedAlpha"
                        }
                        disabledColors.containerColor
                    }
                    val contentRatio = ColorContrast.contrastRatio(disabledColors.contentColor, effectiveDisabledBg)
                    if (contentRatio < disabledContentFloor) {
                        failures += "$ctx disabled contentColor contrast ${"%.2f".format(contentRatio)}:1 < $disabledContentFloor"
                    }
                    val disabledBorderColor = (disabledColors.border?.brush as? SolidColor)?.value
                    if (disabledBorderColor == null) {
                        failures += "$ctx disabled solid border must remain SolidColor"
                    } else {
                        val borderRatio = ColorContrast.contrastRatio(disabledBorderColor, effectiveDisabledBg)
                        if (borderRatio < disabledBorderFloor) {
                            failures += "$ctx disabled border contrast ${"%.2f".format(borderRatio)}:1 < $disabledBorderFloor"
                        }
                    }

                    val transparentDisabled = resolveThemedClickableSurfaceColors(
                        enabled = false,
                        color = Color.Transparent,
                        contentColor = cs.onSurface,
                        border = border,
                        highContrast = highContrast,
                        surfaceColor = cs.surface,
                    )
                    if (transparentDisabled.containerColor != Color.Transparent) {
                        failures += "$ctx transparent disabled container must remain Transparent"
                    }
                    val transparentContentRatio = ColorContrast.contrastRatio(transparentDisabled.contentColor, surfaceOpaque)
                    if (transparentContentRatio < disabledContentFloor) {
                        failures += "$ctx transparent disabled contentColor contrast ${"%.2f".format(transparentContentRatio)}:1 < $disabledContentFloor"
                    }
                }
            }
        }

        assertTrue(
            "resolveThemedClickableSurfaceColors contrast contracts failed:\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun buttonAndIconButtonCalibratorsPropagateHighContrastFloorsAndDefaultsAcrossAll64PalettesAnd21LayoutPacks() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected all 21 canonical layout packs", 21, LayoutPacks.ALL.size)

        val failures = mutableListOf<String>()

        // Mid-contrast pair (~3.8:1): passes standard 3.0:1 chrome floor, fails High-Contrast 4.5:1 floor.
        val midContrastBg = Color(0xFF202020)
        val midContrastFg = Color(0xFF7A7A7A)
        val midContrastRatio = ColorContrast.contrastRatio(midContrastFg, midContrastBg)
        assertTrue(
            "Expected mid-contrast fixture in [3.0, 4.5), got ${"%.2f".format(midContrastRatio)}",
            midContrastRatio >= ColorContrast.WCAG_AA_CHROME && midContrastRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )

        val highContrastBg = Color(0xFF202020)
        val highContrastFg = Color(0xFFE0E0E0)
        assertTrue(
            "Expected high-contrast fixture >= 4.5",
            ColorContrast.contrastRatio(highContrastFg, highContrastBg) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )

        for (highContrast in listOf(false, true)) {
            val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)
            val expectedTextFloor = ColorContrast.textFloor(highContrast)
            val expectedDisabledAlpha = if (highContrast) {
                ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
            } else {
                ThemedControlStateTokens.DISABLED_ALPHA
            }

            for (palette in Palettes.ALL) {
                for (layout in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                    val lp = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = layout,
                        colorScheme = cs,
                        extra = lp,
                        paletteEffects = palette.effects,
                        paletteDesktopAdaptation = palette.desktopAdaptation,
                        highContrast = highContrast,
                    )
                    val ctx = "${palette.key}/${layout.key}/hc=$highContrast"

                    // 1. ThemedControlStateTokens.resolve must default highContrast to look.highContrast.
                    val defaultResolvedTokens = ThemedControlStateTokens.resolve(look, cs)
                    val explicitTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = highContrast)
                    if (defaultResolvedTokens != explicitTokens) {
                        failures += "$ctx ThemedControlStateTokens.resolve(look, cs) did not inherit look.highContrast"
                    }
                    if (defaultResolvedTokens.highContrast != highContrast) {
                        failures += "$ctx defaultResolvedTokens.highContrast=${defaultResolvedTokens.highContrast} != $highContrast"
                    }
                    if (defaultResolvedTokens.disabledAlpha != expectedDisabledAlpha) {
                        failures += "$ctx defaultResolvedTokens.disabledAlpha=${defaultResolvedTokens.disabledAlpha} != $expectedDisabledAlpha"
                    }

                    val surfaceOpaque = cs.surface.copy(alpha = 1f)
                    val cardSurfaceOpaque = if (look.cardSurface.alpha < 1f) {
                        ColorContrast.blend(surfaceOpaque, look.cardSurface, look.cardSurface.alpha)
                    } else {
                        look.cardSurface.copy(alpha = 1f)
                    }
                    val glossHighlight = ColorContrast.specularHighlightFor(cs)

                    // 2. calibrateThemedButtonColors: filled destructive PRIMARY (explicit & omitted stateTokens).
                    val rawPrimary = ButtonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                        disabledContainerColor = cs.onSurface.copy(alpha = 0.12f),
                        disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
                    )
                    val primaryExplicit = calibrateThemedButtonColors(
                        colors = rawPrimary,
                        variant = ThemedButtonVariant.PRIMARY,
                        look = look,
                        colorScheme = cs,
                        stateTokens = explicitTokens,
                    )
                    val primaryOmitted = calibrateThemedButtonColors(
                        colors = rawPrimary,
                        variant = ThemedButtonVariant.PRIMARY,
                        look = look,
                        colorScheme = cs,
                    )
                    if (primaryOmitted != primaryExplicit) {
                        failures += "$ctx calibrateThemedButtonColors(PRIMARY) omitted stateTokens diverged from explicit"
                    }
                    val expectedPrimaryDisabledContainer = ColorContrast.blend(
                        cardSurfaceOpaque,
                        cs.error.copy(alpha = 1f),
                        expectedDisabledAlpha,
                    )
                    if (primaryOmitted.disabledContainerColor != expectedPrimaryDisabledContainer) {
                        failures += "$ctx primary disabledContainerColor did not use disabledAlpha=$expectedDisabledAlpha"
                    }
                    val primaryDisabledRatio = ColorContrast.contrastRatio(
                        primaryOmitted.disabledContentColor,
                        primaryOmitted.disabledContainerColor,
                    )
                    if (primaryDisabledRatio < expectedChromeFloor) {
                        failures += "$ctx primary disabled contrast ${"%.2f".format(primaryDisabledRatio)}:1 < $expectedChromeFloor:1"
                    }
                    if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                        val base = cs.error.copy(alpha = 1f)
                        val glossed = ColorContrast.aeroGlossCompositedSurface(base, glossHighlight)
                        val baseRatio = ColorContrast.contrastRatio(primaryOmitted.contentColor, base)
                        val glossedRatio = ColorContrast.contrastRatio(primaryOmitted.contentColor, glossed)
                        if (baseRatio < expectedTextFloor || glossedRatio < expectedTextFloor) {
                            failures += "$ctx GLOSS primary enabled contrast (${"%.2f".format(baseRatio)} / ${"%.2f".format(glossedRatio)}) < $expectedTextFloor:1"
                        }
                    }

                    // 3. calibrateThemedButtonColors: non-filled OUTLINED (explicit & omitted stateTokens).
                    val rawOutlined = ButtonColors(
                        containerColor = Color.Transparent,
                        contentColor = cs.error,
                        disabledContainerColor = Color.Transparent,
                        disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
                    )
                    val outlinedExplicit = calibrateThemedButtonColors(
                        colors = rawOutlined,
                        variant = ThemedButtonVariant.OUTLINED,
                        look = look,
                        colorScheme = cs,
                        stateTokens = explicitTokens,
                    )
                    val outlinedOmitted = calibrateThemedButtonColors(
                        colors = rawOutlined,
                        variant = ThemedButtonVariant.OUTLINED,
                        look = look,
                        colorScheme = cs,
                    )
                    if (outlinedOmitted != outlinedExplicit) {
                        failures += "$ctx calibrateThemedButtonColors(OUTLINED) omitted stateTokens diverged from explicit"
                    }
                    if (outlinedOmitted.disabledContainerColor != Color.Transparent) {
                        failures += "$ctx outlined disabledContainerColor must stay Transparent"
                    }
                    if (ColorContrast.contrastRatio(outlinedOmitted.disabledContentColor, surfaceOpaque) < expectedChromeFloor ||
                        ColorContrast.contrastRatio(outlinedOmitted.disabledContentColor, cardSurfaceOpaque) < expectedChromeFloor
                    ) {
                        failures += "$ctx outlined disabled contrast < $expectedChromeFloor:1"
                    }

                    // 4. Explicit disabled color preservation thresholds (mid-contrast 3.8:1 vs high-contrast >= 4.5:1).
                    val explicitHighColors = ButtonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                        disabledContainerColor = highContrastBg,
                        disabledContentColor = highContrastFg,
                    )
                    val calibratedExplicitHigh = calibrateThemedButtonColors(
                        colors = explicitHighColors,
                        variant = ThemedButtonVariant.PRIMARY,
                        look = look,
                        colorScheme = cs,
                    )
                    if (calibratedExplicitHigh.disabledContainerColor != highContrastBg ||
                        calibratedExplicitHigh.disabledContentColor != highContrastFg
                    ) {
                        failures += "$ctx explicit >= 4.5:1 disabled pair was not preserved verbatim"
                    }

                    val explicitMidColors = ButtonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                        disabledContainerColor = midContrastBg,
                        disabledContentColor = midContrastFg,
                    )
                    val calibratedExplicitMid = calibrateThemedButtonColors(
                        colors = explicitMidColors,
                        variant = ThemedButtonVariant.PRIMARY,
                        look = look,
                        colorScheme = cs,
                    )
                    if (!highContrast) {
                        if (calibratedExplicitMid.disabledContainerColor != midContrastBg ||
                            calibratedExplicitMid.disabledContentColor != midContrastFg
                        ) {
                            failures += "$ctx standard mode must preserve explicit 3.8:1 disabled pair verbatim"
                        }
                    } else {
                        val recalibratedMidRatio = ColorContrast.contrastRatio(
                            calibratedExplicitMid.disabledContentColor,
                            calibratedExplicitMid.disabledContainerColor,
                        )
                        if (recalibratedMidRatio < expectedChromeFloor) {
                            failures += "$ctx high-contrast mode must recalibrate explicit 3.8:1 disabled pair to >= 4.5:1 (got ${"%.2f".format(recalibratedMidRatio)})"
                        }
                    }

                    // 5. calibrateThemedIconButtonColors: standard & filled tonal (explicit & omitted stateTokens).
                    val rawStandardIcon = IconButtonColors(
                        containerColor = Color.Transparent,
                        contentColor = cs.error,
                        disabledContainerColor = Color.Transparent,
                        disabledContentColor = cs.error.copy(alpha = 0.38f),
                    )
                    val stdIconExplicit = calibrateThemedIconButtonColors(
                        colors = rawStandardIcon,
                        isFilledTonal = false,
                        look = look,
                        colorScheme = cs,
                        stateTokens = explicitTokens,
                    )
                    val stdIconOmitted = calibrateThemedIconButtonColors(
                        colors = rawStandardIcon,
                        isFilledTonal = false,
                        look = look,
                        colorScheme = cs,
                    )
                    if (stdIconOmitted != stdIconExplicit) {
                        failures += "$ctx calibrateThemedIconButtonColors(standard) omitted stateTokens diverged from explicit"
                    }
                    if (ColorContrast.contrastRatio(stdIconOmitted.disabledContentColor, surfaceOpaque) < expectedChromeFloor ||
                        ColorContrast.contrastRatio(stdIconOmitted.disabledContentColor, cardSurfaceOpaque) < expectedChromeFloor
                    ) {
                        failures += "$ctx standard icon disabled contrast < $expectedChromeFloor:1"
                    }

                    val rawTonalIcon = IconButtonColors(
                        containerColor = cs.errorContainer,
                        contentColor = cs.onErrorContainer,
                        disabledContainerColor = cs.onSurface.copy(alpha = 0.12f),
                        disabledContentColor = cs.onSurface.copy(alpha = 0.38f),
                    )
                    val tonalIconExplicit = calibrateThemedIconButtonColors(
                        colors = rawTonalIcon,
                        isFilledTonal = true,
                        look = look,
                        colorScheme = cs,
                        stateTokens = explicitTokens,
                    )
                    val tonalIconOmitted = calibrateThemedIconButtonColors(
                        colors = rawTonalIcon,
                        isFilledTonal = true,
                        look = look,
                        colorScheme = cs,
                    )
                    if (tonalIconOmitted != tonalIconExplicit) {
                        failures += "$ctx calibrateThemedIconButtonColors(tonal) omitted stateTokens diverged from explicit"
                    }
                    val expectedTonalDisabledContainer = ColorContrast.blend(
                        cardSurfaceOpaque,
                        cs.errorContainer.copy(alpha = 1f),
                        expectedDisabledAlpha,
                    )
                    if (tonalIconOmitted.disabledContainerColor != expectedTonalDisabledContainer) {
                        failures += "$ctx tonal icon disabledContainerColor did not use disabledAlpha=$expectedDisabledAlpha"
                    }
                    if (ColorContrast.contrastRatio(tonalIconOmitted.disabledContentColor, tonalIconOmitted.disabledContainerColor) < expectedChromeFloor) {
                        failures += "$ctx tonal icon disabled contrast < $expectedChromeFloor:1"
                    }
                    if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                        val base = cs.errorContainer.copy(alpha = 1f)
                        val glossed = ColorContrast.aeroGlossCompositedSurface(base, glossHighlight)
                        val baseRatio = ColorContrast.contrastRatio(tonalIconOmitted.contentColor, base)
                        val glossedRatio = ColorContrast.contrastRatio(tonalIconOmitted.contentColor, glossed)
                        if (baseRatio < expectedTextFloor || glossedRatio < expectedTextFloor) {
                            failures += "$ctx GLOSS tonal icon enabled contrast (${"%.2f".format(baseRatio)} / ${"%.2f".format(glossedRatio)}) < $expectedTextFloor:1"
                        }
                    }

                    // 6. resolveThemedFilledTonalIconButtonColors (explicit & omitted stateTokens).
                    val resolvedTonalExplicit = resolveThemedFilledTonalIconButtonColors(
                        look = look,
                        colorScheme = cs,
                        stateTokens = explicitTokens,
                    )
                    val resolvedTonalOmitted = resolveThemedFilledTonalIconButtonColors(
                        look = look,
                        colorScheme = cs,
                    )
                    if (resolvedTonalOmitted != resolvedTonalExplicit) {
                        failures += "$ctx resolveThemedFilledTonalIconButtonColors omitted stateTokens diverged from explicit"
                    }
                    if (ColorContrast.contrastRatio(resolvedTonalOmitted.disabledContentColor, resolvedTonalOmitted.disabledContainerColor) < expectedChromeFloor) {
                        failures += "$ctx resolved filled tonal icon disabled contrast < $expectedChromeFloor:1"
                    }
                    if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                        val base = cs.secondaryContainer.copy(alpha = 1f)
                        val glossed = ColorContrast.aeroGlossCompositedSurface(base, glossHighlight)
                        val baseRatio = ColorContrast.contrastRatio(resolvedTonalOmitted.contentColor, base)
                        val glossedRatio = ColorContrast.contrastRatio(resolvedTonalOmitted.contentColor, glossed)
                        if (baseRatio < expectedTextFloor || glossedRatio < expectedTextFloor) {
                            failures += "$ctx GLOSS resolved filled tonal icon enabled contrast (${"%.2f".format(baseRatio)} / ${"%.2f".format(glossedRatio)}) < $expectedTextFloor:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Button/icon button High-Contrast calibration contracts failed across 64 palettes × 21 layout packs:\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
