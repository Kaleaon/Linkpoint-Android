package app.linkpoint.viewer.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.Typography
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.ui.components.AeroControlSurfaceMode
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.FrostedControlSurfaceMode
import app.linkpoint.viewer.ui.components.SheetDragHandleStyle
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedIconButtonSurfaceKind
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.artDecoDiamondBorderColor
import app.linkpoint.viewer.ui.components.resolveAeroControlSurfaceMode
import app.linkpoint.viewer.ui.components.resolveArtDecoCheckboxColors
import app.linkpoint.viewer.ui.components.resolveArtDecoRadioColors
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurfaceMode
import app.linkpoint.viewer.ui.components.resolveNestedFrostedInsetEnvelope
import app.linkpoint.viewer.ui.components.resolveRoundedSliderTrackHeight
import app.linkpoint.viewer.ui.components.resolveRoundedSliderTrackStrokeWidth
import app.linkpoint.viewer.ui.components.resolveSegmentedBlockCornerRadius
import app.linkpoint.viewer.ui.components.resolveSheetShaderBottomCornerRadius
import app.linkpoint.viewer.ui.components.resolveSheetShaderCornerRadii
import app.linkpoint.viewer.ui.components.resolveSkinSliderAlpha
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedDropdownSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedIconButtonContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedIconButtonSurfaceSpec
import app.linkpoint.viewer.ui.components.resolveThemedOutlinedButtonBorderPolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveXmbCheckboxColors
import app.linkpoint.viewer.ui.components.resolveXmbControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveXmbRadioColors
import app.linkpoint.viewer.ui.components.resolveXmbSliderOrbColors
import app.linkpoint.viewer.ui.components.resolveXmbSwitchColors
import app.linkpoint.viewer.ui.components.sheetDragHandleShapeFor
import app.linkpoint.viewer.ui.components.sheetDragHandleStyleFor
import app.linkpoint.viewer.ui.components.sheetLeadingEdgeShapeFor
import app.linkpoint.viewer.ui.components.sheetTopShapeFor
import app.linkpoint.viewer.ui.loginHeaderDotShape
import app.linkpoint.viewer.ui.moreTileAppliesBackdropInsideSurfaceClip
import app.linkpoint.viewer.ui.previewCardAppliesBackdropInsideSurfaceClip
import app.linkpoint.viewer.ui.previewCardBorder
import app.linkpoint.viewer.ui.previewCardTopRuleWidth
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import app.linkpoint.viewer.ui.resolveViewportHoverTooltipFrameStyle
import app.linkpoint.viewer.ui.worldDockedViewportHostShapeFor
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LookTokenAndControlContractPart3Test : LookTokenAndControlContractTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun sharedSurfaceBackdropPolicyUnifiesThemedSurfaceAndDropdownMenusAcrossAllPalettesAndPacks() {
        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val callerBorder = BorderStroke(2.dp, scheme.primary)
                val isShaderTreatment = look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                    look.surfaceTreatment == SurfaceTreatment.GLOSS

                // 1. ThemedSurface across roles
                for (role in ThemedSurfaceRole.entries) {
                    val (style, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = role,
                        shadowElevation = 6.dp,
                    )
                    val (_, explicitSurfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = true,
                        role = role,
                        border = callerBorder,
                        shadowElevation = 6.dp,
                    )
                    val expectsShader = style.containerColor != Color.Transparent &&
                        style.containerColor.alpha >= 0.7f &&
                        isShaderTreatment
                    val stargateTacticalFrameOwnsBorder =
                        role == ThemedSurfaceRole.VIEWPORT_OVERLAY &&
                            look.toolPanelChrome.frameOwnsOuterBorder &&
                            look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.STARGATE_TACTICAL_FRAME
                    if (role == ThemedSurfaceRole.VIEWPORT_OVERLAY) {
                        assertEquals("$tag ThemedSurface(VIEWPORT_OVERLAY) default containerColor", look.viewportOverlaySurface, style.containerColor)
                        assertEquals("$tag ThemedSurface(VIEWPORT_OVERLAY) default border", look.viewportOverlayBorder, style.border)
                        if (!expectsShader) {
                            if (stargateTacticalFrameOwnsBorder) {
                                assertNull("$tag ThemedSurface(VIEWPORT_OVERLAY) Stargate tactical frame suppresses flat surfaceBorder", surfacePolicy.surfaceBorder)
                                val (_, optOutPolicy) = resolveThemedSurfacePolicy(
                                    look = look,
                                    colorScheme = scheme,
                                    glassEnabled = true,
                                    role = role,
                                    shadowElevation = 6.dp,
                                    allowTacticalFrame = false,
                                )
                                assertEquals("$tag ThemedSurface(VIEWPORT_OVERLAY) allowTacticalFrame=false restores default surfaceBorder", look.viewportOverlayBorder, optOutPolicy.surfaceBorder)
                            } else {
                                assertEquals("$tag ThemedSurface(VIEWPORT_OVERLAY) non-shader default surfaceBorder", look.viewportOverlayBorder, surfacePolicy.surfaceBorder)
                            }
                        }
                    }
                    assertEquals("$tag ThemedSurface($role) useShaderBackdrop", expectsShader, surfacePolicy.useShaderBackdrop)
                    if (expectsShader) {
                        assertEquals("$tag ThemedSurface($role) surfaceColor must be transparent", Color.Transparent, surfacePolicy.surfaceColor)
                        assertEquals("$tag ThemedSurface($role) tonalElevation must be 0.dp", 0.dp, surfacePolicy.tonalElevation)
                        assertEquals("$tag ThemedSurface($role) shadowElevation must be 0.dp", 0.dp, surfacePolicy.shadowElevation)
                        assertNull("$tag ThemedSurface($role) must omit default border on shader", surfacePolicy.surfaceBorder)
                        if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                            assertNull("$tag ThemedSurface($role) frosted must route solid caller border into rim", explicitSurfacePolicy.surfaceBorder)
                            assertEquals("$tag ThemedSurface($role) frosted must route caller border color to rim", scheme.primary, explicitSurfacePolicy.frostedRimBorderColor)
                            assertEquals("$tag ThemedSurface($role) frosted must route caller border width to rim", 2.dp, explicitSurfacePolicy.frostedRimBorderWidth)
                            assertNull("$tag ThemedSurface($role) frosted must leave glossRimBorderColor null", explicitSurfacePolicy.glossRimBorderColor)
                        } else {
                            assertNull("$tag ThemedSurface($role) gloss must route solid caller border into rim", explicitSurfacePolicy.surfaceBorder)
                            assertEquals("$tag ThemedSurface($role) gloss must route caller border color to gloss rim", scheme.primary, explicitSurfacePolicy.glossRimBorderColor)
                            assertNull("$tag ThemedSurface($role) gloss without caller border must leave glossRimBorderColor null", surfacePolicy.glossRimBorderColor)
                        }
                        assertEquals("$tag ThemedSurface($role) caller border must still zero shadow", 0.dp, explicitSurfacePolicy.shadowElevation)
                    } else {
                        val expectedShadow = if (look.overlayShadowPolicy == ShadowPolicy.NONE || style.containerColor == Color.Transparent) 0.dp else 6.dp
                        assertEquals("$tag ThemedSurface($role) non-shader shadow obeys ShadowPolicy", expectedShadow, surfacePolicy.shadowElevation)
                        val callerBorderIsNeutralOutline = scheme.primary.copy(alpha = 1f) == scheme.outline.copy(alpha = 1f) ||
                            scheme.primary.copy(alpha = 1f) == scheme.outlineVariant.copy(alpha = 1f)
                        val suppressesSolidSurfaceBorder = ((role == ThemedSurfaceRole.CARD || role == ThemedSurfaceRole.TILE) && (pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET)) ||
                            (role != ThemedSurfaceRole.VIEWPORT_OVERLAY && pack.look.card == CardStyle.TONAL && !look.highContrast) ||
                            (LookResolver.isSharpBevel(look) && callerBorderIsNeutralOutline) ||
                            stargateTacticalFrameOwnsBorder
                        if (suppressesSolidSurfaceBorder) {
                            assertNull("$tag ${pack.look.card} ThemedSurface($role) suppresses 4-sided solid caller border", explicitSurfacePolicy.surfaceBorder)
                        } else {
                            assertEquals("$tag ThemedSurface($role) non-shader preserves caller border", callerBorder, explicitSurfacePolicy.surfaceBorder)
                        }
                    }
                    val surfaceContrastRef = if (style.containerColor == Color.Transparent) {
                        scheme.surface
                    } else {
                        style.containerColor.copy(alpha = 1f)
                    }
                    assertMinContrast(
                        "$tag ThemedSurface($role) frostedRimBorderColor",
                        surfacePolicy.frostedRimBorderColor,
                        surfaceContrastRef,
                        ColorContrast.WCAG_AA_CHROME,
                    )

                    val (_, fallbackSurfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = false,
                        role = role,
                        border = callerBorder,
                        shadowElevation = 4.dp,
                    )
                    assertFalse("$tag ThemedSurface($role) glassEnabled=false disables shader", fallbackSurfacePolicy.useShaderBackdrop)
                    val fallbackCallerBorderIsNeutralOutline = scheme.primary.copy(alpha = 1f) == scheme.outline.copy(alpha = 1f) ||
                        scheme.primary.copy(alpha = 1f) == scheme.outlineVariant.copy(alpha = 1f)
                    val suppressesSolidFallbackBorder = ((role == ThemedSurfaceRole.CARD || role == ThemedSurfaceRole.TILE) && (pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET)) ||
                        (role != ThemedSurfaceRole.VIEWPORT_OVERLAY && pack.look.card == CardStyle.TONAL && !look.highContrast) ||
                        (LookResolver.isSharpBevel(look) && fallbackCallerBorderIsNeutralOutline) ||
                        stargateTacticalFrameOwnsBorder
                    if (suppressesSolidFallbackBorder) {
                        assertNull("$tag ${pack.look.card} ThemedSurface($role) glassEnabled=false suppresses 4-sided solid caller border", fallbackSurfacePolicy.surfaceBorder)
                    } else {
                        assertEquals("$tag ThemedSurface($role) glassEnabled=false restores caller border", callerBorder, fallbackSurfacePolicy.surfaceBorder)
                    }
                    if (look.surfaceTreatment == SurfaceTreatment.FROSTED &&
                        style.containerColor != Color.Transparent &&
                        style.containerColor.alpha >= 0.7f
                    ) {
                        assertEquals("$tag ThemedSurface($role) frosted fallback must be opaque", 1f, fallbackSurfacePolicy.surfaceColor.alpha, 0.001f)
                    }
                }

                // Low-alpha tinted ThemedSurface must not activate shader backdrop; wireframe chrome
                // packs (Brutalist and Terminal) composite translucent containers onto opaque surface,
                // while other chrome profiles preserve tint alpha.
                val tintedColor = scheme.primary.copy(alpha = 0.12f)
                val (tintedStyle, tintedPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    containerColor = tintedColor,
                )
                assertFalse("$tag low-alpha ThemedSurface must not activate shader backdrop", tintedPolicy.useShaderBackdrop)
                if (look.usesWireframeChromePolicy) {
                    val expectedBackdrop = if (
                        look.cardSurface != Color.Transparent &&
                        look.cardSurface != Color.Unspecified &&
                        look.cardSurface.alpha > 0f
                    ) {
                        look.cardSurface.copy(alpha = 1f)
                    } else {
                        scheme.surface.copy(alpha = 1f)
                    }
                    val expectedWireframe = ColorContrast.compositeOver(tintedColor, expectedBackdrop).copy(alpha = 1f)
                    assertEquals("$tag wireframe low-alpha ThemedSurface must composite onto opaque surface", expectedWireframe, tintedStyle.containerColor)
                    assertEquals("$tag wireframe low-alpha ThemedSurface backdrop must match opaque container", expectedWireframe, tintedPolicy.surfaceColor)
                } else {
                    assertEquals("$tag low-alpha ThemedSurface must preserve tint alpha", tintedColor, tintedPolicy.surfaceColor)
                }

                // 2. ThemedDropdownMenu & ThemedExposedDropdownMenu
                val (dropdownStyle, dropdownPolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    tonalElevation = 3.dp,
                    shadowElevation = 8.dp,
                )
                val (_, explicitDropdownPolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = true,
                    border = callerBorder,
                    useDefaultBorder = false,
                    tonalElevation = 3.dp,
                    shadowElevation = 8.dp,
                )
                val expectsDropdownShader = dropdownStyle.containerColor != Color.Transparent && isShaderTreatment
                assertEquals("$tag Dropdown useShaderBackdrop", expectsDropdownShader, dropdownPolicy.useShaderBackdrop)
                if (expectsDropdownShader) {
                    assertEquals("$tag Dropdown shader surfaceColor must be transparent", Color.Transparent, dropdownPolicy.surfaceColor)
                    assertEquals("$tag Dropdown shader tonalElevation must be 0.dp", 0.dp, dropdownPolicy.tonalElevation)
                    assertEquals("$tag Dropdown shader shadowElevation must be 0.dp", 0.dp, dropdownPolicy.shadowElevation)
                    assertNull("$tag Dropdown shader must omit default M3 border", dropdownPolicy.surfaceBorder)
                    if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                        assertNull("$tag Dropdown frosted must route solid caller border into rim", explicitDropdownPolicy.surfaceBorder)
                        assertEquals("$tag Dropdown frosted must route caller border color to rim", scheme.primary, explicitDropdownPolicy.frostedRimBorderColor)
                        assertEquals("$tag Dropdown frosted must route caller border width to rim", 2.dp, explicitDropdownPolicy.frostedRimBorderWidth)
                        assertNull("$tag Dropdown frosted must leave glossRimBorderColor null", explicitDropdownPolicy.glossRimBorderColor)
                    } else {
                        assertNull("$tag Dropdown gloss must route solid caller border into rim", explicitDropdownPolicy.surfaceBorder)
                        assertEquals("$tag Dropdown gloss must route caller border color to gloss rim", scheme.primary, explicitDropdownPolicy.glossRimBorderColor)
                        assertNull("$tag Dropdown gloss without caller border must leave glossRimBorderColor null", dropdownPolicy.glossRimBorderColor)
                    }
                    assertEquals("$tag Dropdown shader with caller border must zero shadow", 0.dp, explicitDropdownPolicy.shadowElevation)
                } else {
                    assertEquals("$tag Dropdown non-shader preserves shadow", 8.dp, dropdownPolicy.shadowElevation)
                    if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
                        assertEquals("$tag Dropdown AQUA_PORCELAIN style containerColor must be opaque", 1f, dropdownStyle.containerColor.alpha, 0.001f)
                        assertEquals("$tag Dropdown AQUA_PORCELAIN glassEnabled=true must be opaque", 1f, dropdownPolicy.surfaceColor.alpha, 0.001f)
                    }
                    if (LookResolver.isSharpBevel(look)) {
                        assertNull("$tag Dropdown sharp-bevel omits flat default border", dropdownPolicy.surfaceBorder)
                    } else {
                        assertEquals("$tag Dropdown non-shader preserves default border", dropdownStyle.border, dropdownPolicy.surfaceBorder)
                    }
                    assertEquals("$tag Dropdown non-shader preserves caller border", callerBorder, explicitDropdownPolicy.surfaceBorder)
                }
                val dropdownContrastRef = if (dropdownStyle.containerColor == Color.Transparent) {
                    scheme.surface
                } else {
                    dropdownStyle.containerColor.copy(alpha = 1f)
                }
                assertMinContrast(
                    "$tag Dropdown frostedRimBorderColor",
                    dropdownPolicy.frostedRimBorderColor,
                    dropdownContrastRef,
                    ColorContrast.WCAG_AA_CHROME,
                )

                val (_, fallbackDropdownPolicy) = resolveThemedDropdownSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    shadowElevation = 8.dp,
                )
                assertFalse("$tag Dropdown glassEnabled=false disables shader", fallbackDropdownPolicy.useShaderBackdrop)
                if (
                    (look.surfaceTreatment == SurfaceTreatment.FROSTED || look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) &&
                    dropdownStyle.containerColor != Color.Transparent
                ) {
                    assertEquals("$tag Dropdown fallback must be opaque", 1f, fallbackDropdownPolicy.surfaceColor.alpha, 0.001f)
                }
            }
        }

        // Edge case: non-SolidColor caller brush on frosted ThemedSurface falls back cleanly without crashing
        val glassPalette = Palettes.ALL.first()
        val glassScheme = buildLinkpointColorScheme(glassPalette, LayoutPacks.LIQUID_GLASS)
        val glassExtra = buildLinkpointExtraColors(glassPalette, LayoutPacks.LIQUID_GLASS)
        val glassLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, glassScheme, glassExtra)
        val gradientBorder = BorderStroke(2.dp, Brush.horizontalGradient(listOf(glassScheme.primary, glassScheme.secondary)))
        val (_, gradientPolicy) = resolveThemedSurfacePolicy(
            look = glassLook,
            colorScheme = glassScheme,
            glassEnabled = true,
            border = gradientBorder,
        )
        assertTrue("Gradient caller border keeps frosted shader backdrop active", gradientPolicy.useShaderBackdrop)
        assertEquals("Non-SolidColor caller border falls back to Surface border without crashing", gradientBorder, gradientPolicy.surfaceBorder)
        assertEquals("Non-SolidColor caller border keeps default 1.dp frosted rim width", 1.dp, gradientPolicy.frostedRimBorderWidth)

        // Edge case: ThemedButton(OUTLINED) single-rim routing and glassEnabled=false / disabled fallbacks
        val glassStateTokens = ThemedControlStateTokens.resolve(glassLook, glassScheme)
        val frostedOutlinedDefault = resolveThemedOutlinedButtonBorderPolicy(
            enabled = true,
            isRetroBevel = false,
            look = glassLook,
            stateTokens = glassStateTokens,
            glassEnabled = true,
        )
        assertTrue("Frosted enabled outlined button must route border to rim", frostedOutlinedDefault.useFrostedRimBorder)
        assertNull("Frosted enabled outlined button must pass null border to OutlinedButton", frostedOutlinedDefault.buttonBorder)
        assertEquals(glassLook.outlinedButtonBorder, frostedOutlinedDefault.frostedRimBorderColor)
        assertEquals(glassLook.controlBorderWidth, frostedOutlinedDefault.frostedRimBorderWidth)

        val customOutline = BorderStroke(2.dp, glassScheme.error)
        val frostedOutlinedCustom = resolveThemedOutlinedButtonBorderPolicy(
            enabled = true,
            isRetroBevel = false,
            look = glassLook,
            stateTokens = glassStateTokens,
            glassEnabled = true,
            callerBorder = customOutline,
        )
        assertTrue("Frosted enabled outlined button with caller border routes to rim", frostedOutlinedCustom.useFrostedRimBorder)
        assertNull("Frosted enabled outlined button with caller border omits OutlinedButton border", frostedOutlinedCustom.buttonBorder)
        assertEquals(glassScheme.error, frostedOutlinedCustom.frostedRimBorderColor)
        assertEquals(2.dp, frostedOutlinedCustom.frostedRimBorderWidth)

        val frostedOutlinedNoGlass = resolveThemedOutlinedButtonBorderPolicy(
            enabled = true,
            isRetroBevel = false,
            look = glassLook,
            stateTokens = glassStateTokens,
            glassEnabled = false,
            callerBorder = customOutline,
        )
        assertFalse("glassEnabled=false must not route outlined button border to rim", frostedOutlinedNoGlass.useFrostedRimBorder)
        assertEquals("glassEnabled=false must preserve OutlinedButton border", customOutline, frostedOutlinedNoGlass.buttonBorder)

        val frostedOutlinedDisabled = resolveThemedOutlinedButtonBorderPolicy(
            enabled = false,
            isRetroBevel = false,
            look = glassLook,
            stateTokens = glassStateTokens,
            glassEnabled = true,
        )
        assertFalse("Disabled outlined button skips frosted shader and keeps OutlinedButton border", frostedOutlinedDisabled.useFrostedRimBorder)
        assertNotNull("Disabled outlined button must retain its BorderStroke", frostedOutlinedDisabled.buttonBorder)
        assertEquals(glassStateTokens.buttonOutlinedDisabledBorderColor, frostedOutlinedDisabled.frostedRimBorderColor)
    }

    @Test
    fun bottomSheetShaderCornersStayFlatAndMacAquaPreviewClipsInsideSurfaceShape() {
        val shaderPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.FRUTIGER_AERO,
        )
        assertEquals(
            "Expected all five FROSTED and GLOSS shader-backed packs",
            setOf(
                NavChrome.BOTTOM_DOCK,
                NavChrome.LIQUID_GLASS,
                NavChrome.ORBITAL_HUD,
                NavChrome.PSP_XMB,
                NavChrome.FRUTIGER_AERO,
            ),
            shaderPacks.map { it.navChrome }.toSet(),
        )

        for (pack in LayoutPacks.ALL) {
            val topShape = sheetTopShapeFor(pack)
            assertEquals(
                "${pack.key} bottom sheet shader bottomCornerRadius must be 0.dp for flat bottom edges",
                0.dp,
                resolveSheetShaderBottomCornerRadius(pack, topShape),
            )
            val topRadii = resolveSheetShaderCornerRadii(pack, topShape)
            assertEquals(
                "${pack.key} bottom sheet shader bottomStart must be 0.dp",
                0.dp,
                topRadii.bottomStart,
            )
            assertEquals(
                "${pack.key} bottom sheet shader bottomEnd must be 0.dp",
                0.dp,
                topRadii.bottomEnd,
            )
            if (pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER) {
                assertEquals(
                    "${pack.key} asymmetric bottom sheet shader must cut only topEnd at 8.dp",
                    SurfaceCornerRadii(topStart = 0.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
                    topRadii,
                )
            } else if (pack.chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER) {
                assertEquals(
                    "${pack.key} symmetric bottom sheet shader must cut both top corners at 8.dp",
                    SurfaceCornerRadii(topStart = 8.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
                    topRadii,
                )
            }

            val sideShape = sheetLeadingEdgeShapeFor(pack)
            val sideRadii = resolveSheetShaderCornerRadii(pack, sideShape)
            assertEquals(
                "${pack.key} trailing side sheet shader topEnd must be 0.dp",
                0.dp,
                sideRadii.topEnd,
            )
            assertEquals(
                "${pack.key} trailing side sheet shader bottomEnd must be 0.dp",
                0.dp,
                sideRadii.bottomEnd,
            )
            when {
                pack.look.card == CardStyle.CAP -> {
                    val scale = when (LookResolver.densityTokensFor(pack).densityProfile) {
                        DensityProfile.COMPACT -> 0.90f
                        DensityProfile.STANDARD -> 1.00f
                        DensityProfile.COMFORTABLE -> 1.15f
                    }
                    assertEquals(
                        "${pack.key} CAP trailing side sheet shader must preserve density-scaled asymmetric 24dp/10dp leading radii",
                        SurfaceCornerRadii(
                            topStart = 24.dp * scale,
                            topEnd = 0.dp,
                            bottomEnd = 0.dp,
                            bottomStart = 10.dp * scale,
                        ),
                        sideRadii,
                    )
                }

                pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER -> {
                    assertEquals(
                        "${pack.key} asymmetric trailing side sheet shader must cut only bottomStart at 8.dp",
                        SurfaceCornerRadii(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
                        sideRadii,
                    )
                }

                else -> {
                    assertEquals(
                        "${pack.key} trailing side sheet shader topStart must match bottomStart",
                        sideRadii.topStart,
                        sideRadii.bottomStart,
                    )
                }
            }

            val palette = Palettes.ALL.first()
            val look = LookResolver.resolve(
                pack,
                buildLinkpointColorScheme(palette, pack),
                buildLinkpointExtraColors(palette, pack),
            )
            if (pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER) {
                assertEquals(
                    "${pack.key} chamfer drag handle must use cyberpunkChamferShape(2.dp)",
                    cyberpunkChamferShape(2.dp),
                    sheetDragHandleShapeFor(SheetDragHandleStyle.CHAMFERED_BAR, look),
                )
                assertEquals(
                    "${pack.key} desktop taskbar focus indicator must use cyberpunkChamferShape(2.dp)",
                    cyberpunkChamferShape(2.dp),
                    LookResolver.desktopTaskbarFocusIndicatorShapeFor(look),
                )
            } else if (pack.chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER) {
                assertEquals(
                    "${pack.key} chamfer drag handle must keep symmetric CutCornerShape(2.dp)",
                    CutCornerShape(2.dp),
                    sheetDragHandleShapeFor(SheetDragHandleStyle.CHAMFERED_BAR, look),
                )
                assertEquals(
                    "${pack.key} desktop taskbar focus indicator must keep symmetric CutCornerShape(2.dp)",
                    CutCornerShape(2.dp),
                    LookResolver.desktopTaskbarFocusIndicatorShapeFor(look),
                )
            }
            assertEquals(
                "${pack.key} floating world drawer must use pack panelShape",
                look.panelShape,
                worldDockedViewportHostShapeFor(
                    pack = pack,
                    panelShape = look.panelShape,
                    dockedTrailingDrawerActive = true,
                ),
            )
            assertEquals(
                "${pack.key} bottom-docked world drawer must keep sheetTopShapeFor(pack)",
                topShape,
                worldDockedViewportHostShapeFor(
                    pack = pack,
                    panelShape = look.panelShape,
                    dockedTrailingDrawerActive = false,
                ),
            )
        }
        assertEquals(
            "RectangleShape must resolve to SurfaceCornerRadii.Zero",
            SurfaceCornerRadii.Zero,
            resolveSheetShaderCornerRadii(LayoutPacks.POLISHED, RectangleShape),
        )
        for (pack in shaderPacks) {
            val modalShape = RoundedCornerShape(pack.cornerLarge)
            assertEquals(
                "${pack.key} centered modal shape must preserve rounded bottomCornerRadius",
                pack.cornerLarge,
                resolveSheetShaderBottomCornerRadius(pack, modalShape),
            )
            assertEquals(
                "${pack.key} centered modal shape must preserve all four rounded corners",
                SurfaceCornerRadii.all(pack.cornerLarge),
                resolveSheetShaderCornerRadii(pack, modalShape),
            )
        }

        // LiveDesignPreviewCard and More screen must clip MAC_AQUA pinstripes and PSP_XMB silk waves inside Surface's rounded shapes
        for (chrome in PreviewCardChrome.entries) {
            assertEquals(
                "$chrome previewCardAppliesBackdropInsideSurfaceClip must be true only for MAC_AQUA_PINSTRIPE and PSP_XMB_FROSTED",
                chrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE ||
                    chrome == PreviewCardChrome.PSP_XMB_FROSTED,
                previewCardAppliesBackdropInsideSurfaceClip(chrome),
            )
        }
        for (navChrome in NavChrome.entries) {
            assertEquals(
                "$navChrome moreTileAppliesBackdropInsideSurfaceClip must be true only for MAC_AQUA",
                navChrome == NavChrome.MAC_AQUA,
                moreTileAppliesBackdropInsideSurfaceClip(navChrome),
            )
        }
        assertEquals(
            "MAC_AQUA must resolve PreviewCardChrome.MAC_AQUA_PINSTRIPE",
            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            LookResolver.previewCardChromeFor(LayoutPacks.MAC_AQUA),
        )
        assertEquals(
            "PSP_XMB must resolve PreviewCardChrome.PSP_XMB_FROSTED",
            PreviewCardChrome.PSP_XMB_FROSTED,
            LookResolver.previewCardChromeFor(LayoutPacks.PSP_XMB),
        )
        assertTrue(
            "MAC_AQUA previewShape must be RoundedCornerShape",
            LookResolver.cardShapeFor(LayoutPacks.MAC_AQUA) is RoundedCornerShape,
        )
        assertTrue(
            "PSP_XMB previewShape must be RoundedCornerShape",
            LookResolver.cardShapeFor(LayoutPacks.PSP_XMB) is RoundedCornerShape,
        )
        val macAquaPalette = Palettes.ALL.first()
        val macAquaLook = LookResolver.resolve(
            LayoutPacks.MAC_AQUA,
            buildLinkpointColorScheme(macAquaPalette, LayoutPacks.MAC_AQUA),
            buildLinkpointExtraColors(macAquaPalette, LayoutPacks.MAC_AQUA),
        )
        assertTrue(
            "MAC_AQUA tileShape must be RoundedCornerShape",
            macAquaLook.tileShape is RoundedCornerShape,
        )
    }

    @Test
    fun pspXmbLoginHeaderDotClipsWithCircleShapeDespiteSoftBadgeShape() {
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
        val resolved = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra)

        assertEquals(LoginHeaderStyle.PSP_XMB_DOT, resolved.loginHeaderStyle)
        assertEquals(RoundedCornerShape(8.dp), resolved.badgeShape)
        assertEquals(
            "LoginHeaderStyle.PSP_XMB_DOT must clip its indicator dot with CircleShape",
            CircleShape,
            loginHeaderDotShape(resolved.loginHeaderStyle, resolved.badgeShape),
        )
    }

    @Test
    fun stargateResolvesChamferNavIndicatorAvatarClipElevatedDepthAndDedicatedPreviewChrome() {
        val stargateNav = LookResolver.navIndicatorShapeFor(LayoutPacks.STARGATE)
        assertTrue(
            "Stargate navIndicatorShapeFor must return CutCornerShape",
            stargateNav is CutCornerShape,
        )
        assertTrue(
            "Cyberpunk CardStyle.CHAMFER navIndicatorShapeFor must return CutCornerShape",
            LookResolver.navIndicatorShapeFor(LayoutPacks.CYBERPUNK) is CutCornerShape,
        )
        assertEquals(
            "Stargate avatarClipShapeFor must return CutCornerShape(6.dp)",
            CutCornerShape(6.dp),
            LookResolver.avatarClipShapeFor(LayoutPacks.STARGATE),
        )
        assertEquals(
            "Stargate previewCardChromeFor must return PreviewCardChrome.STARGATE_COMMAND",
            PreviewCardChrome.STARGATE_COMMAND,
            LookResolver.previewCardChromeFor(LayoutPacks.STARGATE),
        )
        assertEquals(
            "Cyberpunk previewCardChromeFor must remain PreviewCardChrome.CYBERPUNK_CHAMFER",
            PreviewCardChrome.CYBERPUNK_CHAMFER,
            LookResolver.previewCardChromeFor(LayoutPacks.CYBERPUNK),
        )

        val root = loadSkinContractsRoot()
        val previewCardChromeNames = root
            .getValue("chromeEnums")
            .jsonObject
            .getValue("PreviewCardChrome")
            .jsonArray
            .map { it.jsonObject.getValue("name").jsonPrimitive.content }
            .toSet()
        assertTrue(
            "skin-contracts.v1.json must declare PreviewCardChrome.STARGATE_COMMAND",
            PreviewCardChrome.STARGATE_COMMAND.name in previewCardChromeNames,
        )

        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK)) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(ShadowPolicy.ELEVATED, resolved.shadowPolicy)
            assertTrue(
                "${pack.key} CardStyle.CHAMFER under ShadowPolicy.ELEVATED must have non-zero cardElevation (was ${resolved.cardElevation})",
                resolved.cardElevation > 0.dp,
            )
            assertEquals("${pack.key} cardElevation must resolve to 2.dp", 2.dp, resolved.cardElevation)
        }

        val stargateNoneShadow = LayoutPacks.STARGATE.copy(shadowPolicy = ShadowPolicy.NONE)
        val stargateNoneScheme = buildLinkpointColorScheme(palette, stargateNoneShadow)
        val stargateNoneExtra = buildLinkpointExtraColors(palette, stargateNoneShadow)
        assertEquals(
            "CardStyle.CHAMFER under ShadowPolicy.NONE must remain 0.dp",
            0.dp,
            LookResolver.resolve(stargateNoneShadow, stargateNoneScheme, stargateNoneExtra).cardElevation,
        )

        for (nonePack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.LCARS, LayoutPacks.METRO)) {
            val scheme = buildLinkpointColorScheme(palette, nonePack)
            val extra = buildLinkpointExtraColors(palette, nonePack)
            assertEquals(
                "${nonePack.key} ShadowPolicy.NONE pack must remain 0.dp cardElevation",
                0.dp,
                LookResolver.resolve(nonePack, scheme, extra).cardElevation,
            )
        }
    }

    @Test
    fun sliderTrackStyleMapsStargateArtDecoAndPressToPackNativeStyles() {
        assertEquals(SliderTrackStyle.CHAMFERED, LookResolver.sliderTrackStyleFor(LayoutPacks.STARGATE))
        assertEquals(SliderTrackStyle.HAIRLINE, LookResolver.sliderTrackStyleFor(LayoutPacks.RULE_RAIL))
        assertEquals(SliderTrackStyle.HAIRLINE, LookResolver.sliderTrackStyleFor(LayoutPacks.PRESS))
        assertEquals(SliderTrackStyle.ROUNDED, LookResolver.sliderTrackStyleFor(LayoutPacks.PSP_XMB))

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(LookResolver.sliderTrackStyleFor(pack), resolved.sliderTrackStyle)
            assertEquals(resolved.sliderTrackStyle, resolved.controlProfile.sliderTrackStyle)
        }
    }

    @Test
    fun pspXmbControlsConsumeResolvedContrastTokensAndSlimRoundedTrackAcrossAll64Palettes() {
        assertEquals(SliderTrackStyle.ROUNDED, LookResolver.sliderTrackStyleFor(LayoutPacks.PSP_XMB))
        assertEquals(5.dp, resolveRoundedSliderTrackHeight(SliderThumbStyle.XMB_ORB))
        assertEquals(8.dp, resolveRoundedSliderTrackHeight(SliderThumbStyle.AQUA_ORB))
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val modeLabel = if (highContrast) "High Contrast" else "standard"
                val tag = "${palette.key} × ${LayoutPacks.PSP_XMB.key} ($modeLabel)"
                val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB, scheme, highContrast = highContrast)
                val resolved = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra, highContrast = highContrast)

                assertEquals("$tag sliderTrackStyle must be ROUNDED", SliderTrackStyle.ROUNDED, resolved.sliderTrackStyle)
                assertEquals("$tag controlProfile.sliderTrackStyle must be ROUNDED", SliderTrackStyle.ROUNDED, resolved.controlProfile.sliderTrackStyle)
                assertEquals(
                    "$tag XMB control border width must be ${if (highContrast) "2.dp" else "1.5.dp"}",
                    if (highContrast) 2.dp else 1.5.dp,
                    resolveXmbControlBorderWidth(resolved),
                )
                assertEquals(
                    "$tag ROUNDED slider track stroke width must be ${if (highContrast) "2.dp" else "1.dp"}",
                    if (highContrast) 2.dp else 1.dp,
                    resolveRoundedSliderTrackStrokeWidth(resolved),
                )

                val switchOn = resolveXmbSwitchColors(resolved, checked = true)
                val switchOff = resolveXmbSwitchColors(resolved, checked = false)
                assertEquals("$tag XMB_LINE checked track must use controlTrackOn", resolved.controlTrackOn, switchOn.trackLine)
                assertEquals("$tag XMB_LINE unchecked track must use controlBorder", resolved.controlBorder, switchOff.trackLine)
                assertEquals("$tag XMB_LINE checked thumb fill must use controlTrackOn", resolved.controlTrackOn, switchOn.thumbFill)
                assertEquals("$tag XMB_LINE unchecked thumb fill must use controlTrackOff", resolved.controlTrackOff, switchOff.thumbFill)
                assertEquals("$tag XMB_LINE checked thumb border must use controlThumbOn", resolved.controlThumbOn, switchOn.thumbBorder)
                assertEquals("$tag XMB_LINE unchecked thumb border must use controlBorder", resolved.controlBorder, switchOff.thumbBorder)

                val checkboxOn = resolveXmbCheckboxColors(resolved, checked = true)
                val checkboxOff = resolveXmbCheckboxColors(resolved, checked = false)
                assertEquals("$tag XMB_GLOW checked fill must use controlTrackOn", resolved.controlTrackOn, checkboxOn.boxFill)
                assertEquals("$tag XMB_GLOW unchecked fill must be Transparent", Color.Transparent, checkboxOff.boxFill)
                assertEquals("$tag XMB_GLOW checked border must use controlTrackOn", resolved.controlTrackOn, checkboxOn.border)
                assertEquals("$tag XMB_GLOW unchecked border must use controlBorder", resolved.controlBorder, checkboxOff.border)
                assertEquals("$tag XMB_GLOW checkmark tint must use controlThumbOn", resolved.controlThumbOn, checkboxOn.checkTint)

                val radioOn = resolveXmbRadioColors(resolved, selected = true)
                val radioOff = resolveXmbRadioColors(resolved, selected = false)
                assertEquals("$tag XMB_RING selected border must use controlTrackOn", resolved.controlTrackOn, radioOn.ringBorder)
                assertEquals("$tag XMB_RING unselected border must use controlBorder", resolved.controlBorder, radioOff.ringBorder)
                assertEquals("$tag XMB_RING inner dot must use controlTrackOn", resolved.controlTrackOn, radioOn.dotFill)

                val orb = resolveXmbSliderOrbColors(resolved)
                assertEquals("$tag XMB_ORB fill must use controlTrackOn", resolved.controlTrackOn, orb.fill)
                assertEquals("$tag XMB_ORB border must use controlThumbOn", resolved.controlThumbOn, orb.border)

                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val textFloor = ColorContrast.textFloor(highContrast)
                assertMinContrast("$tag XMB_LINE off track vs surface", switchOff.trackLine, resolved.cardContrastSurface, chromeFloor)
                assertMinContrast("$tag XMB_LINE off thumb border vs surface", switchOff.thumbBorder, resolved.cardContrastSurface, chromeFloor)
                assertMinContrast("$tag XMB_LINE on thumb border vs fill", switchOn.thumbBorder, switchOn.thumbFill, textFloor)
                assertMinContrast("$tag XMB_GLOW off border vs surface", checkboxOff.border, resolved.cardContrastSurface, chromeFloor)
                assertMinContrast("$tag XMB_GLOW checkmark vs box fill", checkboxOn.checkTint, checkboxOn.boxFill, textFloor)
                assertMinContrast("$tag XMB_RING unselected ring vs surface", radioOff.ringBorder, resolved.cardContrastSurface, chromeFloor)
                assertMinContrast("$tag XMB_ORB border vs orb fill", orb.border, orb.fill, textFloor)
            }
        }
    }

    @Test
    fun compactDockHoverTooltipAndRoundedSliderTrackScaleBordersInHighContrast() {
        assertEquals(SliderTrackStyle.ROUNDED, LookResolver.sliderTrackStyleFor(LayoutPacks.COMPACT))
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${LayoutPacks.COMPACT.key}"
            val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT, stdScheme, highContrast = false)
            val stdLook = LookResolver.resolve(LayoutPacks.COMPACT, stdScheme, stdExtra, highContrast = false)

            val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.COMPACT, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.COMPACT, hcScheme, highContrast = true)
            val hcLook = LookResolver.resolve(LayoutPacks.COMPACT, hcScheme, hcExtra, highContrast = true)

            val stdTooltip = resolveViewportHoverTooltipFrameStyle(LayoutPacks.COMPACT, stdLook, stdScheme, stdExtra)
            val hcTooltip = resolveViewportHoverTooltipFrameStyle(LayoutPacks.COMPACT, hcLook, hcScheme, hcExtra)
            assertEquals("$tag standard-contrast tooltip borderWidthDp must be 1.dp", 1.dp, stdTooltip.borderWidthDp)
            assertEquals("$tag high-contrast tooltip borderWidthDp must be 2.dp", 2.dp, hcTooltip.borderWidthDp)

            assertEquals("$tag standard-contrast rounded slider stroke must be 1.dp", 1.dp, resolveRoundedSliderTrackStrokeWidth(stdLook))
            assertEquals("$tag high-contrast rounded slider stroke must be 2.dp", 2.dp, resolveRoundedSliderTrackStrokeWidth(hcLook))
        }

        // Verify sharp non-tonal (METRO) and tonal (M3_EXPRESSIVE) tooltip branches preserve standard contrast and scale in high contrast
        val samplePalette = Palettes.ALL.first()
        val metroStdScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.METRO, highContrast = false)
        val metroStdExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.METRO, metroStdScheme, highContrast = false)
        val metroStdLook = LookResolver.resolve(LayoutPacks.METRO, metroStdScheme, metroStdExtra, highContrast = false)
        val metroHcScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.METRO, highContrast = true)
        val metroHcExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.METRO, metroHcScheme, highContrast = true)
        val metroHcLook = LookResolver.resolve(LayoutPacks.METRO, metroHcScheme, metroHcExtra, highContrast = true)
        assertEquals(
            "METRO sharp tooltip standard-contrast borderWidthDp must be 1.dp",
            1.dp,
            resolveViewportHoverTooltipFrameStyle(LayoutPacks.METRO, metroStdLook, metroStdScheme, metroStdExtra).borderWidthDp,
        )
        assertEquals(
            "METRO sharp tooltip high-contrast borderWidthDp must match controlBorderWidth",
            metroHcLook.controlBorderWidth,
            resolveViewportHoverTooltipFrameStyle(LayoutPacks.METRO, metroHcLook, metroHcScheme, metroHcExtra).borderWidthDp,
        )

        val m3StdScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.M3_EXPRESSIVE, highContrast = false)
        val m3StdExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.M3_EXPRESSIVE, m3StdScheme, highContrast = false)
        val m3StdLook = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3StdScheme, m3StdExtra, highContrast = false)
        val m3HcScheme = buildLinkpointColorScheme(samplePalette, LayoutPacks.M3_EXPRESSIVE, highContrast = true)
        val m3HcExtra = buildLinkpointExtraColors(samplePalette, LayoutPacks.M3_EXPRESSIVE, m3HcScheme, highContrast = true)
        val m3HcLook = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3HcScheme, m3HcExtra, highContrast = true)
        assertEquals(
            "M3_EXPRESSIVE tonal tooltip standard-contrast borderWidthDp must be 0.dp",
            0.dp,
            resolveViewportHoverTooltipFrameStyle(LayoutPacks.M3_EXPRESSIVE, m3StdLook, m3StdScheme, m3StdExtra).borderWidthDp,
        )
        assertEquals(
            "M3_EXPRESSIVE tonal tooltip high-contrast borderWidthDp must be 2.dp",
            2.dp,
            resolveViewportHoverTooltipFrameStyle(LayoutPacks.M3_EXPRESSIVE, m3HcLook, m3HcScheme, m3HcExtra).borderWidthDp,
        )
    }

    @Test
    fun artDecoDiamondControlsConsumeResolvedContrastTokensAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${LayoutPacks.RULE_RAIL.key}"
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val resolved = LookResolver.resolve(LayoutPacks.RULE_RAIL, scheme, extra)

            assertEquals("$tag checkboxStyle must be ART_DECO_DIAMOND", CheckboxControlStyle.ART_DECO_DIAMOND, resolved.controlProfile.checkboxStyle)
            assertEquals("$tag radioStyle must be ART_DECO_DIAMOND", RadioControlStyle.ART_DECO_DIAMOND, resolved.controlProfile.radioStyle)

            assertEquals("$tag ART_DECO_DIAMOND active border must use controlTrackOn", resolved.controlTrackOn, artDecoDiamondBorderColor(active = true, resolved = resolved))
            assertEquals("$tag ART_DECO_DIAMOND inactive border must use controlBorder", resolved.controlBorder, artDecoDiamondBorderColor(active = false, resolved = resolved))

            val checkboxOn = resolveArtDecoCheckboxColors(resolved, checked = true)
            val checkboxOff = resolveArtDecoCheckboxColors(resolved, checked = false)
            assertEquals("$tag ART_DECO_DIAMOND checked fill must use controlTrackOn", resolved.controlTrackOn, checkboxOn.boxFill)
            assertEquals("$tag ART_DECO_DIAMOND unchecked fill must be Transparent", Color.Transparent, checkboxOff.boxFill)
            assertEquals("$tag ART_DECO_DIAMOND checked border must use controlTrackOn", resolved.controlTrackOn, checkboxOn.border)
            assertEquals("$tag ART_DECO_DIAMOND unchecked border must use controlBorder", resolved.controlBorder, checkboxOff.border)
            assertEquals("$tag ART_DECO_DIAMOND checkmark tint must use controlThumbOn", resolved.controlThumbOn, checkboxOn.checkTint)

            val radioOn = resolveArtDecoRadioColors(resolved, selected = true)
            val radioOff = resolveArtDecoRadioColors(resolved, selected = false)
            assertEquals("$tag ART_DECO_DIAMOND selected border must use controlTrackOn", resolved.controlTrackOn, radioOn.border)
            assertEquals("$tag ART_DECO_DIAMOND unselected border must use controlBorder", resolved.controlBorder, radioOff.border)
            assertEquals("$tag ART_DECO_DIAMOND inner diamond fill must use controlTrackOn", resolved.controlTrackOn, radioOn.innerFill)

            assertMinContrast("$tag ART_DECO_DIAMOND unchecked border vs surface", checkboxOff.border, resolved.cardContrastSurface, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("$tag ART_DECO_DIAMOND checkmark vs box fill", checkboxOn.checkTint, checkboxOn.boxFill, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("$tag ART_DECO_DIAMOND unselected radio border vs surface", radioOff.border, resolved.cardContrastSurface, ColorContrast.WCAG_AA_CHROME)
        }
    }

    @Test
    fun artDecoLeftRailResolvesSharpZeroDpControlTracksAvatarsSheetsAndHairlineSliders() {
        val artDeco = LayoutPacks.RULE_RAIL
        val palette = Palettes.ALL.first()
        val resolved = LookResolver.resolve(
            artDeco,
            buildLinkpointColorScheme(palette, artDeco),
            buildLinkpointExtraColors(palette, artDeco),
        )

        assertTrue("Art Deco must report isSharpCorners", artDeco.isSharpCorners)
        assertEquals(RectangleShape, LookResolver.controlTrackShapeFor(artDeco))
        assertEquals(RectangleShape, resolved.controlTrackShape)
        assertEquals(RectangleShape, LookResolver.avatarClipShapeFor(artDeco))
        assertEquals(RectangleShape, resolved.avatarClipShape)
        assertEquals(SliderTrackStyle.HAIRLINE, LookResolver.sliderTrackStyleFor(artDeco))
        assertEquals(SliderTrackStyle.HAIRLINE, resolved.sliderTrackStyle)
        assertEquals(SliderTrackStyle.HAIRLINE, resolved.controlProfile.sliderTrackStyle)
        assertEquals(RectangleShape, sheetTopShapeFor(artDeco))
        assertEquals(RectangleShape, sheetLeadingEdgeShapeFor(artDeco))

        // Swiss Grid (CardStyle.RULE, sharp 0.dp corners) also resolves sheets to RectangleShape
        assertEquals(RectangleShape, sheetTopShapeFor(LayoutPacks.SWISS))
        assertEquals(RectangleShape, sheetLeadingEdgeShapeFor(LayoutPacks.SWISS))

        // Press keeps its 2dp control tracks, circular avatars, and 3dp cornerMedium sheets
        // (matching ThemedModalChromeContractTest)
        assertTrue(LookResolver.controlTrackShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertEquals(CircleShape, LookResolver.avatarClipShapeFor(LayoutPacks.PRESS))
        assertTrue(sheetTopShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertTrue(sheetLeadingEdgeShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)

        // Rounded packs remain unaffected
        assertTrue(LookResolver.controlTrackShapeFor(LayoutPacks.POLISHED) is RoundedCornerShape)
        assertEquals(CircleShape, LookResolver.avatarClipShapeFor(LayoutPacks.POLISHED))
        assertEquals(SliderTrackStyle.ROUNDED, LookResolver.sliderTrackStyleFor(LayoutPacks.POLISHED))
        assertTrue(sheetTopShapeFor(LayoutPacks.POLISHED) is RoundedCornerShape)
        assertTrue(sheetLeadingEdgeShapeFor(LayoutPacks.POLISHED) is RoundedCornerShape)
    }

    @Test
    fun dropdownContainerStyleResolvesElevatedShadowLcarsContrastBorderAndSurfaceTreatmentAcrossAll21Packs() {
        val testPalettes = listOf(
            Palettes.ALL.first(),
            Palettes.requireByKey("cyber_ice"),
            Palettes.requireByKey("cyberv"),
            Palettes.requireByKey("vaporwave"),
            Palettes.requireByKey("noir"),
            Palettes.requireByKey("lcars"),
        )
        var elevatedCount = 0
        for (pack in LayoutPacks.ALL) {
            if (pack.shadowPolicy == ShadowPolicy.ELEVATED) elevatedCount++
            for (palette in testPalettes) {
                val tag = "${palette.key} × ${pack.key}"
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val style = resolveThemedDropdownContainerStyle(look)

                assertEquals("$tag surfaceTreatment must match look", look.surfaceTreatment, style.surfaceTreatment)
                assertEquals("$tag showCrtBrackets must match CardStyle.CRT", pack.look.card == CardStyle.CRT, style.showCrtBrackets)

                if (look.overlayShadowPolicy == ShadowPolicy.ELEVATED) {
                    assertTrue(
                        "$tag elevated dropdown must have non-zero shadowElevation (was ${style.shadowElevation})",
                        style.shadowElevation > 0.dp,
                    )
                } else {
                    assertEquals("$tag non-elevated or flat wireframe dropdown must have 0.dp shadowElevation", 0.dp, style.shadowElevation)
                }

                if (pack.look.card == CardStyle.CAP) {
                    assertNotNull("$tag LCARS dropdown must resolve contrast-verified fallback border", style.border)
                    val borderColor = (style.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag LCARS fallback border must use SolidColor", borderColor)
                    assertMinContrast(
                        "$tag LCARS dropdown fallback border vs panelSurface",
                        borderColor!!,
                        style.containerColor,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
        assertEquals("Expected 16 ShadowPolicy.ELEVATED packs", 16, elevatedCount)
    }

    @Test
    fun motionResolverHandlesReducedProfileAndPreservesReducedEffectiveProfileWhenCollapsed() {
        val directReduced = MotionResolver.resolve(MotionProfile.REDUCED)
        assertEquals(MotionProfile.REDUCED, directReduced.requestedProfile)
        assertEquals(MotionProfile.REDUCED, directReduced.effectiveProfile)
        assertTrue(directReduced.isMotionCollapsed)
        assertFalse(directReduced.isExpressiveActive)
        assertFalse(directReduced.isSpringSettle)
        assertEquals(0, directReduced.settleDurationMs)
        assertEquals(0, directReduced.pressDurationMs)
        assertEquals(0, directReduced.reflowDurationMs)
        assertEquals(0, directReduced.toggleSlideDurationMs)
        assertEquals(snap<Float>(), directReduced.settleSpec<Float>())
        assertEquals(EnterTransition.None, directReduced.expandEnterTransition())
        assertEquals(ExitTransition.None, directReduced.shrinkExitTransition())

        for (profile in MotionProfile.entries) {
            val collapsed = MotionResolver.collapsedFor(profile)
            assertEquals(profile, collapsed.requestedProfile)
            assertEquals(MotionProfile.REDUCED, collapsed.effectiveProfile)
            assertTrue(collapsed.isMotionCollapsed)
            assertEquals(0, collapsed.settleDurationMs)

            val viaReducedFlag = MotionResolver.resolve(profile, reducedMotion = true)
            assertEquals(MotionProfile.REDUCED, viaReducedFlag.effectiveProfile)
            assertTrue(viaReducedFlag.isMotionCollapsed)

            val viaPowerSuspended = MotionResolver.resolve(profile, powerOrThermalSuspended = true)
            assertEquals(MotionProfile.REDUCED, viaPowerSuspended.effectiveProfile)
            assertTrue(viaPowerSuspended.isMotionCollapsed)
        }
    }

    @Test
    fun skinSliderAlphaAndThemedIconButtonContainerStyleMatchPackContracts() {
        assertEquals(1f, resolveSkinSliderAlpha(enabled = true), 0.0001f)
        assertEquals(1f, resolveSkinSliderAlpha(enabled = true, highContrast = true), 0.0001f)
        assertEquals(0.45f, resolveSkinSliderAlpha(enabled = false), 0.0001f)
        assertEquals(0.45f, resolveSkinSliderAlpha(enabled = false, highContrast = false), 0.0001f)
        assertEquals(0.65f, resolveSkinSliderAlpha(enabled = false, highContrast = true), 0.0001f)
        assertEquals(ChamferedCornerShape(8.dp), ChamferedCornerShape(8.dp))

        val palette = Palettes.ALL.first()
        val transparentColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x61EEEEEE),
        )
        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK, LayoutPacks.M3_EXPRESSIVE)) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val activeStyle = resolveThemedIconButtonContainerStyle(
                look = look,
                enabled = true,
                activeContainer = true,
                baseColors = transparentColors,
                defaultColors = transparentColors,
                hasCustomColors = false,
                secondaryContainer = scheme.secondaryContainer,
                onSecondaryContainer = scheme.onSecondaryContainer,
                primary = scheme.primary,
            )
            assertEquals("${pack.key} active icon button must clip/fill with look.buttonShape", look.buttonShape, activeStyle.shape)
            assertEquals(scheme.secondaryContainer, activeStyle.containerColor)
            val opaqueActiveBg = if (activeStyle.containerColor.alpha < 1f) {
                ColorContrast.compositeOver(activeStyle.containerColor, look.cardContrastSurface)
            } else {
                activeStyle.containerColor.copy(alpha = 1f)
            }
            assertMinContrast(
                "${pack.key} active icon button content vs active container",
                activeStyle.contentColor,
                opaqueActiveBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            if (pack.look.card == CardStyle.TONAL) {
                assertNull("${pack.key} active icon button must omit border under CardStyle.TONAL", activeStyle.borderColor)
            } else {
                val borderColor = activeStyle.borderColor
                assertNotNull("${pack.key} active icon button must keep border under ${pack.look.card}", borderColor)
                assertMinContrast(
                    "${pack.key} active icon button border vs cardContrastSurface",
                    borderColor!!,
                    look.cardContrastSurface,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "${pack.key} active icon button border vs panelSurface",
                    borderColor,
                    look.panelSurface,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun activeThemedIconButtonCalibratesForegroundAndBorderAcrossAll21PacksAndHighContrast() {
        val palette = Palettes.ALL.first()
        val transparentColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x61EEEEEE),
        )
        val customContentColor = Color(0xFF00E5FF)
        val customColors = transparentColors.copy(contentColor = customContentColor)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (pack in LayoutPacks.ALL) {
                val tag = "${pack.key}(hc=$highContrast)"
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(look, scheme, highContrast = highContrast)

                val activeStyle = resolveThemedIconButtonContainerStyle(
                    look = look,
                    enabled = true,
                    activeContainer = true,
                    baseColors = transparentColors,
                    defaultColors = transparentColors,
                    hasCustomColors = false,
                    secondaryContainer = scheme.secondaryContainer,
                    onSecondaryContainer = scheme.onSecondaryContainer,
                    primary = scheme.primary,
                    stateTokens = stateTokens,
                )
                assertEquals("$tag active shape must match look.buttonShape", look.buttonShape, activeStyle.shape)
                assertEquals("$tag active container must use secondaryContainer", scheme.secondaryContainer, activeStyle.containerColor)

                val opaqueActiveBg = if (activeStyle.containerColor.alpha < 1f) {
                    ColorContrast.compositeOver(activeStyle.containerColor, look.cardContrastSurface)
                } else {
                    activeStyle.containerColor.copy(alpha = 1f)
                }
                assertMinContrast(
                    "$tag active icon foreground vs active container",
                    activeStyle.contentColor,
                    opaqueActiveBg,
                    textFloor,
                )
                if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                    val glossedBg = ColorContrast.aeroGlossCompositedSurface(opaqueActiveBg, look.specularHighlight)
                    assertMinContrast(
                        "$tag GLOSS active icon foreground vs peak glossed container",
                        activeStyle.contentColor,
                        glossedBg,
                        textFloor,
                    )
                }

                if (pack.look.card == CardStyle.TONAL && !highContrast) {
                    assertNull("$tag tonal active icon button must omit border in standard contrast", activeStyle.borderColor)
                } else {
                    val border = activeStyle.borderColor
                    assertNotNull("$tag active icon button must render calibrated border", border)
                    assertMinContrast(
                        "$tag active icon border vs cardContrastSurface",
                        border!!,
                        look.cardContrastSurface,
                        chromeFloor,
                    )
                    assertMinContrast(
                        "$tag active icon border vs panelSurface",
                        border,
                        look.panelSurface,
                        chromeFloor,
                    )
                }

                val customStyle = resolveThemedIconButtonContainerStyle(
                    look = look,
                    enabled = true,
                    activeContainer = true,
                    baseColors = customColors,
                    defaultColors = transparentColors,
                    hasCustomColors = true,
                    secondaryContainer = scheme.secondaryContainer,
                    onSecondaryContainer = scheme.onSecondaryContainer,
                    primary = scheme.primary,
                    stateTokens = stateTokens,
                )
                assertEquals("$tag caller-supplied custom contentColor must be preserved", customContentColor, customStyle.contentColor)

                val inactiveStyle = resolveThemedIconButtonContainerStyle(
                    look = look,
                    enabled = true,
                    activeContainer = false,
                    baseColors = transparentColors,
                    defaultColors = transparentColors,
                    hasCustomColors = false,
                    secondaryContainer = scheme.secondaryContainer,
                    onSecondaryContainer = scheme.onSecondaryContainer,
                    primary = scheme.primary,
                    stateTokens = stateTokens,
                )
                assertEquals("$tag inactive container must stay transparent", Color.Transparent, inactiveStyle.containerColor)
                assertNull("$tag inactive border must stay null", inactiveStyle.borderColor)
            }
        }
    }

    @Test
    fun activeThemedIconButtonRoutesSpecialSurfacesAndCalibratesForegroundsAcrossAll21Packs() {
        val palette = Palettes.ALL.first()
        val transparentColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = Color(0xFFEEEEEE),
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color(0x61EEEEEE),
        )
        val frostedPackKeys = setOf("polished", "liquid_glass", "orbital", "psp_xmb")
        val retroBevelPackKeys = setOf("win95", "winamp")

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (pack in LayoutPacks.ALL) {
                val tag = "${pack.key}(hc=$highContrast)"
                val scheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = highContrast)
                val look = LookResolver.resolve(pack, scheme, extra, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(look, scheme, highContrast = highContrast)
                val containerStyle = resolveThemedIconButtonContainerStyle(
                    look = look,
                    enabled = true,
                    activeContainer = true,
                    baseColors = transparentColors,
                    defaultColors = transparentColors,
                    hasCustomColors = false,
                    secondaryContainer = scheme.secondaryContainer,
                    onSecondaryContainer = scheme.onSecondaryContainer,
                    primary = scheme.primary,
                    stateTokens = stateTokens,
                )
                val activeColors = IconButtonColors(
                    containerColor = containerStyle.containerColor,
                    contentColor = containerStyle.contentColor,
                    disabledContainerColor = containerStyle.containerColor,
                    disabledContentColor = stateTokens.filledTonalIconButtonDisabledContentColor,
                )

                when {
                    pack.key in frostedPackKeys && !highContrast -> {
                        val standalone = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = resolveFrostedControlSurfaceMode(look.surfaceTreatment, glassEnabled = true, inFrostedHost = false),
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
                        )
                        assertEquals("$tag standalone frosted must route to FROSTED_STANDALONE_GLASS", ThemedIconButtonSurfaceKind.FROSTED_STANDALONE_GLASS, standalone.kind)
                        val frosted = standalone.frostedButtonSurface
                        assertNotNull("$tag standalone frosted spec must be present", frosted)
                        for (bg in frosted!!.compositeEnvelope) {
                            assertMinContrast("$tag standalone frosted fg vs envelope", standalone.effectiveColors.contentColor, bg, textFloor)
                            assertMinContrast("$tag standalone frosted rim vs envelope", frosted.rimBorderColor, bg, chromeFloor)
                        }

                        val nested = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = resolveFrostedControlSurfaceMode(look.surfaceTreatment, glassEnabled = true, inFrostedHost = true),
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
                        )
                        assertEquals("$tag nested frosted must route to FROSTED_NESTED_INSET", ThemedIconButtonSurfaceKind.FROSTED_NESTED_INSET, nested.kind)
                        assertTrue("$tag nested inset fill must be specified", nested.nestedInsetFill != Color.Unspecified)
                        val nestedEnvelope = resolveNestedFrostedInsetEnvelope(
                            look = look,
                            colorScheme = scheme,
                            isLight = extra.isLight,
                            insetColor = nested.nestedInsetFill,
                        )
                        for (bg in nestedEnvelope) {
                            assertMinContrast("$tag nested frosted fg vs inset envelope", nested.effectiveColors.contentColor, bg, textFloor)
                        }

                        val opaqueFallback = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = false,
                            frostedMode = resolveFrostedControlSurfaceMode(look.surfaceTreatment, glassEnabled = false, inFrostedHost = false),
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
                        )
                        assertEquals("$tag glass-disabled frosted must route to FROSTED_OPAQUE_FALLBACK", ThemedIconButtonSurfaceKind.FROSTED_OPAQUE_FALLBACK, opaqueFallback.kind)
                        assertEquals("$tag opaque fallback container must be fully opaque", 1f, opaqueFallback.effectiveColors.containerColor.alpha, 0.0001f)
                    }

                    pack.key == "frutiger_aero" && !highContrast -> {
                        val standaloneAeroMode = resolveAeroControlSurfaceMode(
                            surfaceTreatment = look.surfaceTreatment,
                            glassEnabled = true,
                            inAeroGlossHost = false,
                        )
                        assertEquals("$tag standalone Aero mode must be STANDALONE_GLOSS", AeroControlSurfaceMode.STANDALONE_GLOSS, standaloneAeroMode)
                        val gloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            aeroMode = standaloneAeroMode,
                        )
                        assertEquals("$tag FRUTIGER_AERO must route to GLOSS", ThemedIconButtonSurfaceKind.GLOSS, gloss.kind)
                        assertEquals("$tag GLOSS M3 container must be transparent", Color.Transparent, gloss.effectiveColors.containerColor)
                        assertMinContrast(
                            "$tag GLOSS fg vs peak glossed surface",
                            gloss.effectiveColors.contentColor,
                            ColorContrast.aeroGlossCompositedSurface(gloss.baseContainer, extra.specularHighlight),
                            textFloor,
                        )

                        val nestedAeroMode = resolveAeroControlSurfaceMode(
                            surfaceTreatment = look.surfaceTreatment,
                            glassEnabled = true,
                            inAeroGlossHost = true,
                        )
                        assertEquals("$tag nested Aero mode must be NESTED_INSET", AeroControlSurfaceMode.NESTED_INSET, nestedAeroMode)
                        val nestedGloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
                            aeroMode = nestedAeroMode,
                        )
                        assertEquals("$tag nested FRUTIGER_AERO must route to GLOSS_NESTED_INSET", ThemedIconButtonSurfaceKind.GLOSS_NESTED_INSET, nestedGloss.kind)
                        assertTrue("$tag nested Aero inset fill must be specified", nestedGloss.nestedInsetFill != Color.Unspecified)
                        assertEquals("$tag nested Aero containerColor must use inset fill", nestedGloss.nestedInsetFill, nestedGloss.effectiveColors.containerColor)
                        assertMinContrast(
                            "$tag nested Aero fg vs inset fill",
                            nestedGloss.effectiveColors.contentColor,
                            nestedGloss.nestedInsetFill,
                            textFloor,
                        )
                        assertTrue("$tag nested Aero rim must be specified", nestedGloss.nestedAeroRimColor != Color.Unspecified)
                        assertMinContrast(
                            "$tag nested Aero rim vs inset fill",
                            nestedGloss.nestedAeroRimColor,
                            nestedGloss.nestedInsetFill,
                            chromeFloor,
                        )
                        assertMinContrast(
                            "$tag nested Aero rim vs glossed host surface",
                            nestedGloss.nestedAeroRimColor,
                            ColorContrast.aeroGlossCompositedSurface(look.cardSurface.copy(alpha = 1f), extra.specularHighlight),
                            chromeFloor,
                        )

                        val glassDisabledAeroMode = resolveAeroControlSurfaceMode(
                            surfaceTreatment = look.surfaceTreatment,
                            glassEnabled = false,
                            inAeroGlossHost = false,
                        )
                        assertEquals("$tag glass-disabled Aero mode must be NONE", AeroControlSurfaceMode.NONE, glassDisabledAeroMode)
                        val glassDisabledGloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = false,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            aeroMode = glassDisabledAeroMode,
                        )
                        assertEquals("$tag glass-disabled FRUTIGER_AERO must route to STANDARD", ThemedIconButtonSurfaceKind.STANDARD, glassDisabledGloss.kind)

                        val disabledStandaloneGloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = false,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            aeroMode = standaloneAeroMode,
                        )
                        assertEquals("$tag disabled standalone FRUTIGER_AERO must route to STANDARD", ThemedIconButtonSurfaceKind.STANDARD, disabledStandaloneGloss.kind)

                        val disabledNestedGloss = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = false,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                            aeroMode = nestedAeroMode,
                        )
                        assertEquals("$tag disabled nested FRUTIGER_AERO must route to STANDARD", ThemedIconButtonSurfaceKind.STANDARD, disabledNestedGloss.kind)

                        assertEquals(
                            "$tag retro bevel must force Aero mode to NONE",
                            AeroControlSurfaceMode.NONE,
                            resolveAeroControlSurfaceMode(
                                surfaceTreatment = SurfaceTreatment.GLOSS,
                                glassEnabled = true,
                                inAeroGlossHost = false,
                                isRetroBevel = true,
                            ),
                        )
                        assertEquals(
                            "$tag non-gloss treatment must force Aero mode to NONE",
                            AeroControlSurfaceMode.NONE,
                            resolveAeroControlSurfaceMode(
                                surfaceTreatment = SurfaceTreatment.STANDARD,
                                glassEnabled = true,
                                inAeroGlossHost = false,
                            ),
                        )
                    }

                    pack.key == "mac_aqua" && !highContrast -> {
                        val aqua = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                        )
                        assertEquals("$tag MAC_AQUA must route to AQUA_PORCELAIN", ThemedIconButtonSurfaceKind.AQUA_PORCELAIN, aqua.kind)
                        assertNotNull("$tag MAC_AQUA must resolve MacAquaButtonGelStyle", aqua.aquaGelStyle)
                        assertEquals("$tag MAC_AQUA M3 container must be transparent", Color.Transparent, aqua.effectiveColors.containerColor)
                    }

                    pack.key in retroBevelPackKeys -> {
                        val retro = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                        )
                        assertEquals("$tag retro pack must route to RETRO_BEVEL", ThemedIconButtonSurfaceKind.RETRO_BEVEL, retro.kind)
                    }

                    pack.key == "skeuomorph" -> {
                        val skeuo = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = FrostedControlSurfaceMode.NONE,
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                        )
                        assertEquals("$tag SKEUOMORPH must route to SKEUOMORPH_BEVEL", ThemedIconButtonSurfaceKind.SKEUOMORPH_BEVEL, skeuo.kind)
                        assertTrue("$tag SKEUOMORPH must apply tactile bevel", skeuo.applySkeuomorphBevel)
                    }

                    else -> {
                        val standard = resolveThemedIconButtonSurfaceSpec(
                            look = look,
                            colorScheme = scheme,
                            colors = activeColors,
                            shape = containerStyle.shape,
                            cornerSmall = pack.cornerSmall,
                            enabled = true,
                            isPressed = false,
                            glassEnabled = true,
                            frostedMode = resolveFrostedControlSurfaceMode(look.surfaceTreatment, glassEnabled = true, inFrostedHost = false),
                            specularHighlight = extra.specularHighlight,
                            isLight = extra.isLight,
                        )
                        assertEquals("$tag non-special or high-contrast pack must route to STANDARD", ThemedIconButtonSurfaceKind.STANDARD, standard.kind)
                        val opaqueActiveBg = if (standard.effectiveColors.containerColor.alpha < 1f) {
                            ColorContrast.compositeOver(standard.effectiveColors.containerColor, look.cardContrastSurface)
                        } else {
                            standard.effectiveColors.containerColor.copy(alpha = 1f)
                        }
                        assertMinContrast(
                            "$tag STANDARD active fg vs container",
                            standard.effectiveColors.contentColor,
                            opaqueActiveBg,
                            textFloor,
                        )
                    }
                }

                val inactiveSpec = resolveThemedIconButtonSurfaceSpec(
                    look = look,
                    colorScheme = scheme,
                    colors = transparentColors,
                    shape = containerStyle.shape,
                    cornerSmall = pack.cornerSmall,
                    enabled = true,
                    isPressed = false,
                    glassEnabled = true,
                    frostedMode = FrostedControlSurfaceMode.NONE,
                    specularHighlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                assertEquals("$tag inactive transparent button must route to NONE", ThemedIconButtonSurfaceKind.NONE, inactiveSpec.kind)
            }
        }
    }

    @Test
    fun m3ExpressivePillShapesRouteThroughLookResolverTokensAndKeepSoftDragHandleFullPill() {
        val palette = Palettes.ALL.first()
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        val m3Scheme = buildLinkpointColorScheme(palette, m3Pack)
        val m3Extra = buildLinkpointExtraColors(palette, m3Pack)
        val m3Look = LookResolver.resolve(m3Pack, m3Scheme, m3Extra)

        // M3 Expressive slider thumb routes through resolved.controlThumbShape (CircleShape -> full vertical pill)
        assertEquals(SliderThumbStyle.M3_EXPRESSIVE_BAR, m3Look.controlProfile.sliderThumbStyle)
        assertEquals(CircleShape, LookResolver.controlThumbShapeFor(m3Pack))
        assertEquals(CircleShape, m3Look.controlThumbShape)

        // M3 Expressive panel badge and sheet drag handle route through resolved.badgeShape
        assertEquals(RoundedCornerShape(999.dp), LookResolver.badgeShapeFor(m3Pack))
        assertEquals(RoundedCornerShape(999.dp), m3Look.badgeShape)
        assertEquals(SheetDragHandleStyle.ROUNDED_PILL, sheetDragHandleStyleFor(m3Pack))
        assertEquals(
            m3Look.badgeShape,
            sheetDragHandleShapeFor(SheetDragHandleStyle.ROUNDED_PILL, m3Look),
        )

        // Every pack using SheetDragHandleStyle.ROUNDED_PILL (including CardStyle.SOFT) must resolve
        // a RoundedCornerShape with corner radius >= 2.dp (full pill on a 4.dp tall drag handle).
        val handleSize = Size(36f, 4f)
        val density = Density(1f)
        var softRoundedPillCount = 0
        for (pack in LayoutPacks.ALL) {
            if (sheetDragHandleStyleFor(pack) != SheetDragHandleStyle.ROUNDED_PILL) continue
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            val handleShape = sheetDragHandleShapeFor(SheetDragHandleStyle.ROUNDED_PILL, look)
            assertEquals("${pack.key} ROUNDED_PILL handle must use resolved.badgeShape", look.badgeShape, handleShape)
            assertTrue(
                "${pack.key} ROUNDED_PILL handle shape must be RoundedCornerShape (was $handleShape)",
                handleShape is RoundedCornerShape,
            )
            val rounded = handleShape as RoundedCornerShape
            val topStartPx = rounded.topStart.toPx(handleSize, density)
            assertTrue(
                "${pack.key} ROUNDED_PILL handle corner radius ($topStartPx) must be >= 2.0px for a 4.dp tall full pill",
                topStartPx >= 2f,
            )
            if (pack.look.card == CardStyle.SOFT) {
                softRoundedPillCount++
                assertTrue(
                    "${pack.key} CardStyle.SOFT badgeShape corner radius ($topStartPx) must be >= 6.0px",
                    topStartPx >= 6f,
                )
            }
        }
        assertTrue("Expected at least one CardStyle.SOFT pack using ROUNDED_PILL", softRoundedPillCount > 0)
    }

    @Test
    fun everySharpCornerPackAvoidsCircleRadioExceptWin95AndNeverUsesRoundedPillDragHandle() {
        assertEquals(21, LayoutPacks.ALL.size)

        // Explicit canonical expectations for the sharp packs fixed in LookResolver.radioShapeFor
        assertEquals(RectangleShape, LookResolver.radioShapeFor(LayoutPacks.METRO))
        assertEquals(CircleShape, LookResolver.radioShapeFor(LayoutPacks.WINAMP))
        assertEquals(RoundedCornerShape(2.dp), LookResolver.radioShapeFor(LayoutPacks.PIP_BOY))
        assertEquals(CircleShape, LookResolver.radioShapeFor(LayoutPacks.WIN95))

        // Press (BOTTOM_EDITORIAL) keeps micro-radius sheet corners while using a SHARP_BAR drag handle
        assertTrue(sheetTopShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertTrue(sheetLeadingEdgeShapeFor(LayoutPacks.PRESS) is RoundedCornerShape)
        assertEquals(SheetDragHandleStyle.SHARP_BAR, sheetDragHandleStyleFor(LayoutPacks.PRESS))

        val sharpPacks = LayoutPacks.ALL.filter { it.cornerProfile == CornerProfile.SHARP || it.isSharpCorners }
        assertTrue("Expected sharp layout packs", sharpPacks.isNotEmpty())
        val allowedSharpDragHandles = setOf(
            SheetDragHandleStyle.SHARP_BAR,
            SheetDragHandleStyle.TERMINAL_RULE,
            SheetDragHandleStyle.CHAMFERED_BAR,
            SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE,
            SheetDragHandleStyle.ART_DECO_STEPPED_RULE,
        )

        for (pack in sharpPacks) {
            val radioShape = LookResolver.radioShapeFor(pack)
            if (pack.navChrome == NavChrome.WIN95_CLASSIC || pack.navChrome == NavChrome.WINAMP_CLASSIC) {
                assertEquals(
                    "${pack.navChrome} preserves intentional retro circular radio well",
                    CircleShape,
                    radioShape,
                )
            } else {
                assertTrue(
                    "Sharp pack ${pack.key} (${pack.navChrome}) must never resolve radioShapeFor to CircleShape",
                    radioShape != CircleShape,
                )
            }

            val handleStyle = sheetDragHandleStyleFor(pack)
            assertTrue(
                "Sharp pack ${pack.key} must never use ROUNDED_PILL drag handle (was $handleStyle)",
                handleStyle != SheetDragHandleStyle.ROUNDED_PILL && handleStyle in allowedSharpDragHandles,
            )
        }
    }

    @Test
    fun terminalWireframePackMatchesCanonicalTokensGeometryAndTightDefaultTypography() {
        val pack = LayoutPacks.TERMINAL
        val canonical = CanonicalLayoutPacks.TERMINAL
        assertEquals(CanonicalLayoutPacks.TERMINAL, LayoutPacks.TERMINAL)
        assertEquals("terminal", pack.key)
        assertEquals(NavChrome.BOTTOM_TERMINAL, pack.navChrome)
        assertEquals(1.dp, pack.borderWidth)
        assertEquals(4.dp, pack.cornerSmall)
        assertEquals(4.dp, pack.cornerMedium)
        assertTrue("TERMINAL must keep uppercaseHeaders enabled", pack.uppercaseHeaders)
        assertEquals(PackFontRegistry.JETBRAINS_MONO, pack.displayFontFamily)
        assertEquals(PackFontRegistry.JETBRAINS_MONO, pack.bodyFontFamily)

        val desktopAdaptation = pack.desktopAdaptation
        assertEquals(DesktopCornerStyle.SHARP, desktopAdaptation.windowChrome.cornerStyle)
        assertEquals(4.dp, desktopAdaptation.windowChrome.panelRadius)
        assertEquals(canonical.desktopAdaptation.windowChrome.shadow, desktopAdaptation.windowChrome.shadow)
        assertTrue("TERMINAL windowChrome shadow must be enabled", desktopAdaptation.windowChrome.shadow.enabled)
        assertEquals(Color(0x99000000), desktopAdaptation.windowChrome.shadow.color)
        assertEquals(canonical.desktopAdaptation.menuBar.dropdownShadow, desktopAdaptation.menuBar.dropdownShadow)
        assertTrue("TERMINAL menuBar dropdownShadow must be enabled", desktopAdaptation.menuBar.dropdownShadow.enabled)
        assertEquals(Color(0x99000000), desktopAdaptation.menuBar.dropdownShadow.color)
        assertEquals(canonical.desktopAdaptation.cameraHud.shadow, desktopAdaptation.cameraHud.shadow)
        assertTrue("TERMINAL cameraHud shadow must be enabled", desktopAdaptation.cameraHud.shadow.enabled)
        assertEquals(Color(0x80000000), desktopAdaptation.cameraHud.shadow.color)

        val geometry = LpLayoutModel.geometryFor(pack.key)
        assertEquals(12, geometry.minMetadataDp)

        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        val resolved = LookResolver.resolve(pack, scheme, extra)
        assertEquals(canonical.desktopAdaptation, resolved.desktopAdaptation)
        assertTrue("TERMINAL keeps flat wireframe overlay chrome contract", resolved.flatOverlayChrome)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val floaterChrome = resolved.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                val tag = "TERMINAL active=$isActive shaded=$isShaded"
                assertEquals("$tag cornerStyle must be SHARP", DesktopCornerStyle.SHARP, floaterChrome.cornerStyle)
                assertEquals("$tag panelRadius must stay 4.dp", 4.dp, floaterChrome.panelRadius)
                assertEquals("$tag bottomCornerRadius must stay 4.dp", 4.dp, floaterChrome.bottomCornerRadius)
                assertEquals("$tag shape must preserve 4.dp corners", RoundedCornerShape(4.dp), floaterChrome.shape)
                assertEquals("$tag borderWidth must stay 1.dp", 1.dp, floaterChrome.borderWidth)
            }
        }

        val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(desktopAdaptation = resolved.desktopAdaptation)
        assertEquals(canonical.desktopAdaptation.menuBar.dropdownShadow, menuBarChrome.dropdownShadow)
        assertTrue("TERMINAL menuBar dropdownShadow must be enabled", menuBarChrome.dropdownShadow.enabled)
        assertEquals(Color(0x99000000), menuBarChrome.dropdownShadow.color)
        assertTrue("TERMINAL menuBar dropdownShadowElevation must be > 0.dp", menuBarChrome.dropdownShadowElevation > 0.dp)

        val cameraHudChrome = LookResolver.resolveDesktopCameraHudChrome(desktopAdaptation = resolved.desktopAdaptation)
        assertEquals(canonical.desktopAdaptation.cameraHud.shadow, cameraHudChrome.shadow)
        assertTrue("TERMINAL cameraHud shadow must be enabled", cameraHudChrome.shadow.enabled)
        assertEquals(Color(0x80000000), cameraHudChrome.shadow.color)
        assertTrue("TERMINAL cameraHud shadowElevation must be > 0.dp", cameraHudChrome.shadowElevation > 0.dp)
        assertEquals(PreviewCardChrome.SWISS_HAIRLINE, resolved.previewCardChrome)
        assertNotEquals(PreviewCardChrome.CRT_TERMINAL, resolved.previewCardChrome)
        assertEquals(1.dp, resolved.cardBorder?.width)
        assertEquals(resolved.cardBorder, previewCardBorder(resolved, scheme, pack))
        assertEquals(1.dp, previewCardBorder(resolved, scheme, pack)?.width)
        assertEquals(0.dp, previewCardTopRuleWidth(resolved))
        assertEquals(RoundedCornerShape(4.dp), resolved.radioShape)
        assertEquals(9.dp, resolved.densityTokens.listSpacing)
        assertEquals(9.dp, resolved.listSpacing)
        assertEquals(2.dp, resolveSegmentedBlockCornerRadius(resolved))
        assertTrue("TERMINAL must use wireframe HUD chrome", LookResolver.usesWireframeHudChrome(pack))
        assertEquals(1.dp, resolved.hudChipActiveBorderWidth)
        assertEquals(1.dp, LookResolver.hudChipActiveCueThicknessFor(pack.navChrome))
        assertEquals(1.dp, resolved.hudOverlayBorderWidth)
        assertEquals(RoundedCornerShape(2.dp), resolved.hudStatusIndicatorShape)
        assertEquals(0.88f, resolved.hudChipInactiveAlpha, 0.0001f)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, resolved.hudOverlaySurfaceAlpha, 0.0001f)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, resolved.hudMacroStripSurfaceAlpha, 0.0001f)
        assertEquals(0.9.sp, resolved.hudChipLabelLetterSpacing)

        val pipBoyResolved = LookResolver.resolve(
            LayoutPacks.PIP_BOY,
            buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY),
            buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY),
        )
        assertEquals(PreviewCardChrome.CRT_TERMINAL, pipBoyResolved.previewCardChrome)
        assertEquals(RoundedCornerShape(2.dp), pipBoyResolved.radioShape)
        assertEquals(10.dp, pipBoyResolved.densityTokens.listSpacing)
        assertEquals(10.dp, pipBoyResolved.listSpacing)
        assertEquals(0.dp, resolveSegmentedBlockCornerRadius(pipBoyResolved))
        assertEquals(1.5.dp, pipBoyResolved.controlBorderWidth)
        assertFalse("PIP_BOY must not use flat wireframe HUD chrome", LookResolver.usesWireframeHudChrome(LayoutPacks.PIP_BOY))
        assertEquals(2.dp, pipBoyResolved.hudChipActiveBorderWidth)
        assertEquals(2.dp, LookResolver.hudChipActiveCueThicknessFor(LayoutPacks.PIP_BOY.navChrome))
        assertEquals(1.5.dp, pipBoyResolved.hudOverlayBorderWidth)
        assertEquals(RoundedCornerShape(2.dp), pipBoyResolved.hudStatusIndicatorShape)

        val defaultType = LayoutPacks.typographyFor(pack, largeTypeEnabled = false)
        val materialDefault = Typography()
        assertTrue(
            "TERMINAL default titleMedium lineHeight (${defaultType.titleMedium.lineHeight}) must be tighter than M3 default (${materialDefault.titleMedium.lineHeight})",
            defaultType.titleMedium.lineHeight.value < materialDefault.titleMedium.lineHeight.value,
        )
        assertTrue(
            "TERMINAL default titleSmall lineHeight (${defaultType.titleSmall.lineHeight}) must be tighter than M3 default (${materialDefault.titleSmall.lineHeight})",
            defaultType.titleSmall.lineHeight.value < materialDefault.titleSmall.lineHeight.value,
        )
        assertTrue(
            "TERMINAL default bodyLarge lineHeight (${defaultType.bodyLarge.lineHeight}) must be tighter than M3 default (${materialDefault.bodyLarge.lineHeight})",
            defaultType.bodyLarge.lineHeight.value < materialDefault.bodyLarge.lineHeight.value,
        )
        assertTrue(
            "TERMINAL default bodyMedium lineHeight (${defaultType.bodyMedium.lineHeight}) must be tighter than M3 default (${materialDefault.bodyMedium.lineHeight})",
            defaultType.bodyMedium.lineHeight.value < materialDefault.bodyMedium.lineHeight.value,
        )
        assertTrue(
            "TERMINAL default labelLarge lineHeight (${defaultType.labelLarge.lineHeight}) must be tighter than M3 default (${materialDefault.labelLarge.lineHeight})",
            defaultType.labelLarge.lineHeight.value < materialDefault.labelLarge.lineHeight.value,
        )
        assertEquals(20.sp, defaultType.titleMedium.lineHeight)
        assertEquals(18.sp, defaultType.titleSmall.lineHeight)
        assertEquals(20.sp, defaultType.bodyLarge.lineHeight)
        assertEquals(18.sp, defaultType.bodyMedium.lineHeight)
        assertEquals(18.sp, defaultType.labelLarge.lineHeight)
        assertEquals(12.sp, defaultType.labelSmall.fontSize)
        assertEquals(
            clampMetadataLineHeight(
                materialDefault.labelSmall.fontSize,
                14.sp,
                geometry.minMetadataDp,
            ),
            defaultType.labelSmall.lineHeight,
        )
    }

    @Test
    fun moreHubChromeConfigResolvesSwissTopHairlineRuleAndOmitsRulesForNonRulePacks() {
        val samplePalettes = listOf(Palettes.byKey("ink"), Palettes.ALL.first(), Palettes.ALL.last()).distinctBy { it.key }
        for (palette in samplePalettes) {
            for (pack in LayoutPacks.ALL) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val tag = "${palette.key}/${pack.key}"

                for (glassEnabled in listOf(true, false)) {
                    val config = resolveMoreHubChromeConfig(
                        layout = pack,
                        look = look,
                        glassEnabled = glassEnabled,
                    )
                    if (pack.look.card == CardStyle.RULE) {
                        assertNull("$tag (glass=$glassEnabled) CardStyle.RULE must not draw 4-sided section border", config.sectionCardBorder)
                        assertNull("$tag (glass=$glassEnabled) CardStyle.RULE must not draw 4-sided profile/tile border", config.profileAndTileBorder)
                        assertEquals("$tag (glass=$glassEnabled) CardStyle.RULE must resolve 1dp top rule", 1.dp, config.topRuleWidth)
                        assertEquals("$tag (glass=$glassEnabled) CardStyle.RULE top rule must use headerDividerColor", look.headerDividerColor, config.topRuleColor)
                        assertTrue(
                            "$tag (glass=$glassEnabled) top rule color must meet WCAG AA chrome contrast",
                            ColorContrast.contrastRatio(config.topRuleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
                        )
                    } else {
                        assertEquals("$tag (glass=$glassEnabled) non-RULE pack must have 0dp top rule", 0.dp, config.topRuleWidth)
                        assertEquals("$tag (glass=$glassEnabled) non-RULE pack must have transparent top rule color", Color.Transparent, config.topRuleColor)
                    }
                }
            }
        }

        val swissPalette = Palettes.byKey("ink")
        val swissLook = LookResolver.resolve(
            LayoutPacks.SWISS,
            buildLinkpointColorScheme(swissPalette, LayoutPacks.SWISS),
            buildLinkpointExtraColors(swissPalette, LayoutPacks.SWISS),
        )
        assertEquals(RectangleShape, swissLook.cardShape)
        assertEquals(0.dp, LayoutPacks.SWISS.cornerMedium)
        val swissConfig = resolveMoreHubChromeConfig(
            layout = LayoutPacks.SWISS,
            look = swissLook,
            glassEnabled = true,
        )
        assertEquals(1.dp, swissConfig.topRuleWidth)
        assertEquals(swissLook.headerDividerColor, swissConfig.topRuleColor)
        assertNull(swissConfig.sectionCardBorder)
        assertNull(swissConfig.profileAndTileBorder)
    }
}
