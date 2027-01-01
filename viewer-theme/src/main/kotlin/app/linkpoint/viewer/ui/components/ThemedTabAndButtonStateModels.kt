package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButtonColors
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.theme.resolveSegmentedTextActiveUnderlineWidth

@Immutable
data class ThemedTabRowStyle(
    val containerColor: Color,
    val contentColor: Color,
    val unselectedContentColor: Color,
    val dividerColor: Color,
    val dividerThickness: Dp,
    val indicatorShape: Shape,
    val showDivider: Boolean = true,
    val showIndicator: Boolean = true,
    val indicatorHeight: Dp? = null,
)

fun resolveThemedTabRowStyle(
    look: ResolvedLook,
    inFrostedHost: Boolean = false,
    glassEnabled: Boolean = true,
    colorScheme: ColorScheme? = null,
    inAeroGlossHost: Boolean = false,
): ThemedTabRowStyle {
    val showIndicator = !look.usesRetroBevelChrome() &&
        !look.usesSkeuomorphTactileBevel() &&
        look.surfaceTreatment != SurfaceTreatment.AQUA_PORCELAIN &&
        look.surfaceTreatment != SurfaceTreatment.GLOSS
    if (look.look.seg == SegStyle.PIVOT) {
        return ThemedTabRowStyle(
            containerColor = Color.Transparent,
            contentColor = look.segActiveContent,
            unselectedContentColor = look.segInactiveContent,
            dividerColor = Color.Transparent,
            dividerThickness = 0.dp,
            indicatorShape = RectangleShape,
            showDivider = false,
            showIndicator = showIndicator,
            indicatorHeight = 2.dp,
        )
    }
    if (look.look.seg == SegStyle.TEXT) {
        return ThemedTabRowStyle(
            containerColor = Color.Transparent,
            contentColor = look.segActiveContent,
            unselectedContentColor = look.segInactiveContent,
            dividerColor = look.headerDividerColor.copy(alpha = look.segmentedDividerAlpha),
            dividerThickness = look.controlBorderWidth,
            indicatorShape = RectangleShape,
            showDivider = true,
            showIndicator = showIndicator,
            indicatorHeight = resolveSegmentedTextActiveUnderlineWidth(look),
        )
    }
    val containerColor = look.sectionSurface
    val dividerStyle = resolveThemedDividerStyle(
        look = look,
        style = ThemedDividerStyle.SINGLE,
        surfaceColor = containerColor,
        highContrast = look.highContrast,
    )
    if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
        return resolveFrostedThemedTabRowStyle(
            look = look,
            containerColor = containerColor,
            dividerStyle = dividerStyle,
            inFrostedHost = inFrostedHost,
            glassEnabled = glassEnabled,
            colorScheme = colorScheme,
            showIndicator = showIndicator,
        )
    }
    if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        val glossHighlight = look.specularHighlight
        if (inAeroGlossHost) {
            val insetContainerColor = colorScheme?.let {
                resolveFrostedInsetContainerColor(colorScheme = it, isLight = look.isLight)
            } ?: containerColor.copy(alpha = if (look.isLight) 0.20f else 0.18f)
            val hostBaseSurface = colorScheme?.surfaceContainerHigh ?: containerColor
            val hostGlossed = ColorContrast.aeroGlossCompositedSurface(
                base = hostBaseSurface,
                highlight = glossHighlight,
            )
            val insetOverBase = ColorContrast.compositeOver(insetContainerColor, hostBaseSurface.copy(alpha = 1f))
            val insetOverGlossed = ColorContrast.compositeOver(insetContainerColor, hostGlossed)
            val nestedEnvelope = listOf(hostBaseSurface.copy(alpha = 1f), hostGlossed, insetOverBase, insetOverGlossed)
            return ThemedTabRowStyle(
                containerColor = insetContainerColor,
                contentColor = ColorContrast.ensureMinContrastAgainstAll(
                    fg = look.textButtonContent,
                    backgrounds = nestedEnvelope,
                    minRatio = look.textFloor,
                ),
                unselectedContentColor = ColorContrast.ensureMinContrastAgainstAll(
                    fg = look.segInactiveContent,
                    backgrounds = nestedEnvelope,
                    minRatio = look.textFloor,
                ),
                dividerColor = ColorContrast.ensureMinContrastAgainstAll(
                    fg = dividerStyle.color,
                    backgrounds = nestedEnvelope,
                    minRatio = look.chromeFloor,
                ),
                dividerThickness = dividerStyle.thickness,
                indicatorShape = look.navIndicatorShape,
                showIndicator = showIndicator,
            )
        }
        val glossedContainer = ColorContrast.aeroGlossCompositedSurface(
            base = containerColor,
            highlight = glossHighlight,
        )
        val contentColor = ColorContrast.bestOnGlossedColor(
            base = containerColor,
            highlight = glossHighlight,
            preferred = look.textButtonContent,
            alternate = look.cardContentColor,
            minRatio = look.textFloor,
        )
        val unselectedContentColor = ColorContrast.bestOnGlossedColor(
            base = containerColor,
            highlight = glossHighlight,
            preferred = look.segInactiveContent,
            alternate = look.cardContentColor,
            minRatio = look.textFloor,
        )
        val dividerColor = ColorContrast.ensureMinContrastAgainstBoth(
            fg = dividerStyle.color,
            bg1 = containerColor.copy(alpha = 1f),
            bg2 = glossedContainer,
            minRatio = look.chromeFloor,
        )
        return ThemedTabRowStyle(
            containerColor = containerColor,
            contentColor = contentColor,
            unselectedContentColor = unselectedContentColor,
            dividerColor = dividerColor,
            dividerThickness = dividerStyle.thickness,
            indicatorShape = look.navIndicatorShape,
            showIndicator = showIndicator,
        )
    }
    if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        val opaqueContainer = containerColor.copy(alpha = 1f)
        val isLightBackdrop = ColorContrast.isLightSurface(opaqueContainer)
        val porcelainHighlight = if (colorScheme != null) {
            ColorContrast.aquaPorcelainHighlightFor(
                colorScheme = colorScheme,
                isLightBackdrop = isLightBackdrop,
                specularHighlight = look.specularHighlight,
            )
        } else if (isLightBackdrop) {
            ColorContrast.WHITE
        } else {
            look.specularHighlight
        }
        val porcelainShadow = colorScheme?.scrim ?: ColorContrast.BLACK
        val porcelainEnvelope = ColorContrast.aquaPorcelainCompositeEnvelope(
            base = opaqueContainer,
            highlight = porcelainHighlight,
            shadow = porcelainShadow,
            isLightBackdrop = isLightBackdrop,
        )
        val contentColor = ColorContrast.bestOnAquaPorcelainColor(
            base = opaqueContainer,
            highlight = porcelainHighlight,
            shadow = porcelainShadow,
            preferred = look.textButtonContent,
            alternate = look.cardContentColor,
            isLightBackdrop = isLightBackdrop,
            minRatio = look.textFloor,
        )
        val unselectedContentColor = ColorContrast.bestOnAquaPorcelainColor(
            base = opaqueContainer,
            highlight = porcelainHighlight,
            shadow = porcelainShadow,
            preferred = look.segInactiveContent,
            alternate = look.cardContentColor,
            isLightBackdrop = isLightBackdrop,
            minRatio = look.textFloor,
        )
        val dividerColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = dividerStyle.color,
            backgrounds = porcelainEnvelope,
            minRatio = look.chromeFloor,
        )
        return ThemedTabRowStyle(
            containerColor = containerColor,
            contentColor = contentColor,
            unselectedContentColor = unselectedContentColor,
            dividerColor = dividerColor,
            dividerThickness = dividerStyle.thickness,
            indicatorShape = look.navIndicatorShape,
            showIndicator = showIndicator,
        )
    }
    val contentColor = ColorContrast.ensureMinContrast(
        look.textButtonContent,
        containerColor,
        look.textFloor,
    )
    val unselectedContentColor = ColorContrast.ensureMinContrast(
        look.segInactiveContent,
        containerColor,
        look.textFloor,
    )
    val dividerColor = ColorContrast.ensureMinContrast(
        dividerStyle.color,
        containerColor,
        look.chromeFloor,
    )
    return ThemedTabRowStyle(
        containerColor = containerColor,
        contentColor = contentColor,
        unselectedContentColor = unselectedContentColor,
        dividerColor = dividerColor,
        dividerThickness = dividerStyle.thickness,
        indicatorShape = look.navIndicatorShape,
        showIndicator = showIndicator,
    )
}

@Immutable
data class ThemedTabColors(
    val selectedContentColor: Color,
    val unselectedContentColor: Color,
    val applyAeroTabGloss: Boolean,
    val selectedAeroTintColor: Color? = null,
    val selectedAeroRimColor: Color? = null,
)

/**
 * Pure JVM-testable tab color and Frutiger Aero single-pass gloss resolver for [ThemedTab].
 * Calibrates both [selectedContentColor] and caller-supplied [unselectedContentColor] against the
 * active tab surface using [ResolvedLook.textFloor], and prevents stacking a second Aero gloss
 * shader when [inAeroGlossHost] is `true`.
 */
fun resolveThemedTabColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    selectedContentColor: Color,
    unselectedContentColor: Color,
    tabRowContainerColor: Color = look.sectionSurface,
    selectedContainerColor: Color = colorScheme.primaryContainer,
    inAeroGlossHost: Boolean = false,
    specularHighlight: Color = look.specularHighlight,
    selected: Boolean = false,
    enabled: Boolean = true,
): ThemedTabColors {
    val isRetroBevel = look.usesRetroBevelChrome()
    val hasVisibleRowContainer = tabRowContainerColor != Color.Transparent && tabRowContainerColor.alpha > 0f
    val opaqueRowContainer = when {
        !hasVisibleRowContainer -> colorScheme.surface.copy(alpha = 1f)
        tabRowContainerColor.alpha < 1f -> ColorContrast.compositeOver(tabRowContainerColor, colorScheme.surface.copy(alpha = 1f))
        else -> tabRowContainerColor
    }
    val hasVisibleSelectedContainer = selectedContainerColor != Color.Transparent && selectedContainerColor.alpha > 0f
    val opaqueSelectedContainer = when {
        !hasVisibleSelectedContainer -> opaqueRowContainer
        selectedContainerColor.alpha < 1f -> ColorContrast.compositeOver(selectedContainerColor, opaqueRowContainer)
        else -> selectedContainerColor
    }
    val isGlossTab = !isRetroBevel && look.surfaceTreatment == SurfaceTreatment.GLOSS
    val isActiveGlossPill = isGlossTab && enabled && hasVisibleSelectedContainer
    val applyAeroTabGloss = isActiveGlossPill && selected && !inAeroGlossHost
    val applyAeroActiveTint = isActiveGlossPill && selected && inAeroGlossHost
    val resolvedSelectedContentColor = when {
        isActiveGlossPill && !inAeroGlossHost -> ColorContrast.bestOnGlossedColor(
            base = opaqueSelectedContainer,
            highlight = specularHighlight,
            preferred = selectedContentColor,
            alternate = colorScheme.onPrimaryContainer,
            minRatio = look.textFloor,
        )

        isActiveGlossPill && inAeroGlossHost -> ColorContrast.bestOnColor(
            container = opaqueSelectedContainer,
            preferred = selectedContentColor,
            alternate = colorScheme.onPrimaryContainer,
            minRatio = look.textFloor,
        )

        isGlossTab && hasVisibleRowContainer -> ColorContrast.bestOnGlossedColor(
            base = opaqueRowContainer,
            highlight = specularHighlight,
            preferred = selectedContentColor,
            alternate = look.cardContentColor,
            minRatio = look.textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            selectedContentColor,
            opaqueRowContainer,
            look.textFloor,
        )
    }
    val resolvedUnselectedContentColor = if (isGlossTab && hasVisibleRowContainer) {
        ColorContrast.bestOnGlossedColor(
            base = opaqueRowContainer,
            highlight = specularHighlight,
            preferred = unselectedContentColor,
            alternate = look.cardContentColor,
            minRatio = look.textFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            unselectedContentColor,
            opaqueRowContainer,
            look.textFloor,
        )
    }
    val selectedAeroRimColor = if (applyAeroActiveTint) {
        val glossedRow = ColorContrast.aeroGlossCompositedSurface(
            base = opaqueRowContainer,
            highlight = specularHighlight,
        )
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = colorScheme.primary,
            bg1 = opaqueSelectedContainer,
            bg2 = glossedRow,
            minRatio = look.chromeFloor,
        )
    } else {
        null
    }
    return ThemedTabColors(
        selectedContentColor = resolvedSelectedContentColor,
        unselectedContentColor = resolvedUnselectedContentColor,
        applyAeroTabGloss = applyAeroTabGloss,
        selectedAeroTintColor = if (applyAeroActiveTint) opaqueSelectedContainer else null,
        selectedAeroRimColor = selectedAeroRimColor,
    )
}

data class ThemedIconButtonContainerStyle(
    val shape: Shape,
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color?,
)

fun resolveThemedIconButtonContainerStyle(
    look: ResolvedLook,
    enabled: Boolean,
    activeContainer: Boolean,
    baseColors: IconButtonColors,
    defaultColors: IconButtonColors,
    hasCustomColors: Boolean,
    secondaryContainer: Color,
    onSecondaryContainer: Color,
    primary: Color,
    stateTokens: ThemedControlStateTokens? = null,
): ThemedIconButtonContainerStyle {
    val highContrast = look.highContrast || stateTokens?.highContrast == true
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val usesActiveFallbackContainer = activeContainer && baseColors.containerColor == Color.Transparent
    val activeContainerColor = if (usesActiveFallbackContainer) {
        secondaryContainer
    } else {
        baseColors.containerColor
    }
    val usesCustomContentColor = hasCustomColors && baseColors.contentColor != defaultColors.contentColor
    val activeContentColor = if (usesActiveFallbackContainer && !usesCustomContentColor) {
        val opaqueActiveContainer = opaqueOverBackground(activeContainerColor, look.cardContrastSurface)
        if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
            ColorContrast.bestOnGlossedColor(
                base = opaqueActiveContainer,
                highlight = look.specularHighlight,
                preferred = onSecondaryContainer,
                alternate = null,
                minRatio = textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                fg = onSecondaryContainer,
                bg = opaqueActiveContainer,
                minRatio = textFloor,
            )
        }
    } else {
        baseColors.contentColor
    }
    val effectiveContainerColor = if (enabled) {
        activeContainerColor
    } else if (usesActiveFallbackContainer) {
        stateTokens?.filledTonalIconButtonDisabledContainerColor ?: activeContainerColor.copy(alpha = 0.38f)
    } else {
        baseColors.disabledContainerColor
    }
    val borderColor = if (activeContainer && (look.look.card != CardStyle.TONAL || highContrast)) {
        val calibratedBorder = ColorContrast.resolveInteractiveBorderColor(
            borderColor = primary,
            backgrounds = listOf(look.cardContrastSurface, look.panelSurface).distinct(),
            minRatio = chromeFloor,
            clampOpaque = true,
        )
        if (enabled) {
            calibratedBorder
        } else {
            stateTokens?.buttonOutlinedDisabledBorderColor ?: if (look.chromeProfile == ChromeProfile.BRUTALIST || highContrast) {
                calibratedBorder
            } else {
                calibratedBorder.copy(alpha = 0.38f)
            }
        }
    } else {
        null
    }
    return ThemedIconButtonContainerStyle(
        shape = look.buttonShape,
        containerColor = effectiveContainerColor,
        contentColor = activeContentColor,
        borderColor = borderColor,
    )
}

fun resolveThemedFilledButtonBorder(
    enabled: Boolean,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
): BorderStroke? = if (isRetroBevel || look.look.card != CardStyle.BOX) {
    null
} else {
    look.borderStroke(
        color = if (enabled) {
            look.outlinedButtonBorder
        } else {
            stateTokens.buttonOutlinedDisabledBorderColor
        },
        enforceContrast = enabled,
    )
}

fun resolveThemedOutlinedButtonBorder(
    enabled: Boolean,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
): BorderStroke? = if (isRetroBevel) {
    null
} else {
    look.borderStroke(
        color = if (enabled) {
            look.outlinedButtonBorder
        } else {
            stateTokens.buttonOutlinedDisabledBorderColor
        },
        enforceContrast = enabled,
    )
}

fun resolveRetroChipBevelRaised(
    selected: Boolean?,
    isPressed: Boolean,
    tokens: RetroControlBevelTokens,
): Boolean = if (selected == true || isPressed) tokens.sunkenPolarity else tokens.raisedPolarity

private fun opaqueOverBackground(color: Color, backgroundOpaque: Color): Color = if (color.alpha < 1f) {
    ColorContrast.blend(backgroundOpaque, color, color.alpha)
} else {
    color.copy(alpha = 1f)
}

private fun calibrateDisabledControlColors(
    enabledContainer: Color,
    rawEnabledContent: Color,
    disabledContainerColor: Color,
    disabledContentColor: Color,
    isFilled: Boolean,
    surfaceOpaque: Color,
    cardSurfaceOpaque: Color,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    treatAlphaTintedEnabledContainerAsDefault: Boolean,
    nonFilledDefaultDisabledFallback: Pair<Color, Color>? = null,
): Pair<Color, Color> {
    val chromeFloor = ColorContrast.chromeFloor(stateTokens.highContrast)
    val m3DefaultDisabledContent = colorScheme.onSurface.copy(alpha = 0.38f)
    val m3DefaultFilledDisabledContainer = colorScheme.onSurface.copy(alpha = 0.12f)
    val disabledContentIsM3Default = disabledContentColor == Color.Unspecified ||
        disabledContentColor == m3DefaultDisabledContent ||
        disabledContentColor == rawEnabledContent.copy(alpha = 0.38f)

    return if (isFilled) {
        val disabledContainerIsM3Default = disabledContainerColor == Color.Unspecified ||
            disabledContainerColor == m3DefaultFilledDisabledContainer ||
            (treatAlphaTintedEnabledContainerAsDefault && disabledContainerColor == enabledContainer.copy(alpha = 0.12f))
        val canPreserveExplicitDisabled = !disabledContainerIsM3Default && !disabledContentIsM3Default && run {
            val effContainerCard = opaqueOverBackground(disabledContainerColor, cardSurfaceOpaque)
            val effContainerSurface = opaqueOverBackground(disabledContainerColor, surfaceOpaque)
            val effContentCard = opaqueOverBackground(disabledContentColor, effContainerCard)
            val effContentSurface = opaqueOverBackground(disabledContentColor, effContainerSurface)
            ColorContrast.contrastRatio(effContentCard, effContainerCard) >= chromeFloor &&
                ColorContrast.contrastRatio(effContentSurface, effContainerSurface) >= chromeFloor
        }
        if (canPreserveExplicitDisabled) {
            disabledContainerColor to disabledContentColor
        } else if (!disabledContainerIsM3Default && disabledContainerColor == Color.Transparent) {
            val calibratedContent = ColorContrast.ensureMinContrastAgainstBoth(
                fg = ColorContrast.blend(opaqueOverBackground(rawEnabledContent, surfaceOpaque), surfaceOpaque, 0.32f),
                bg1 = cardSurfaceOpaque,
                bg2 = surfaceOpaque,
                minRatio = chromeFloor,
            )
            Color.Transparent to calibratedContent
        } else {
            val baseContainerOpaque = opaqueOverBackground(enabledContainer, cardSurfaceOpaque)
            val calibratedContainer = if (!disabledContainerIsM3Default && disabledContainerColor.alpha > 0f) {
                opaqueOverBackground(disabledContainerColor, cardSurfaceOpaque)
            } else {
                ColorContrast.blend(cardSurfaceOpaque, baseContainerOpaque, stateTokens.disabledAlpha)
            }
            val seedContent = if (!disabledContentIsM3Default) {
                opaqueOverBackground(disabledContentColor, calibratedContainer)
            } else {
                ColorContrast.blend(
                    opaqueOverBackground(rawEnabledContent, baseContainerOpaque),
                    calibratedContainer,
                    0.32f,
                )
            }
            val calibratedContent = ColorContrast.ensureMinContrast(
                fg = seedContent,
                bg = calibratedContainer,
                minRatio = chromeFloor,
            )
            calibratedContainer to calibratedContent
        }
    } else {
        val disabledContainerIsTransparent = disabledContainerColor == Color.Unspecified ||
            disabledContainerColor == Color.Transparent ||
            disabledContainerColor.alpha == 0f
        if (disabledContainerIsTransparent) {
            val canPreserveExplicitDisabled = !disabledContentIsM3Default && run {
                val effContentCard = opaqueOverBackground(disabledContentColor, cardSurfaceOpaque)
                val effContentSurface = opaqueOverBackground(disabledContentColor, surfaceOpaque)
                ColorContrast.contrastRatio(effContentCard, cardSurfaceOpaque) >= chromeFloor &&
                    ColorContrast.contrastRatio(effContentSurface, surfaceOpaque) >= chromeFloor
            }
            if (canPreserveExplicitDisabled) {
                Color.Transparent to disabledContentColor
            } else {
                val seedContent = if (!disabledContentIsM3Default) {
                    opaqueOverBackground(disabledContentColor, surfaceOpaque)
                } else {
                    ColorContrast.blend(opaqueOverBackground(rawEnabledContent, surfaceOpaque), surfaceOpaque, 0.32f)
                }
                val calibratedContent = ColorContrast.ensureMinContrastAgainstBoth(
                    fg = seedContent,
                    bg1 = cardSurfaceOpaque,
                    bg2 = surfaceOpaque,
                    minRatio = chromeFloor,
                )
                Color.Transparent to calibratedContent
            }
        } else {
            val disabledContainerIsM3Default = disabledContainerColor == m3DefaultFilledDisabledContainer
            val canPreserveExplicitDisabled = !disabledContainerIsM3Default && !disabledContentIsM3Default && run {
                val effContainerCard = opaqueOverBackground(disabledContainerColor, cardSurfaceOpaque)
                val effContainerSurface = opaqueOverBackground(disabledContainerColor, surfaceOpaque)
                val effContentCard = opaqueOverBackground(disabledContentColor, effContainerCard)
                val effContentSurface = opaqueOverBackground(disabledContentColor, effContainerSurface)
                ColorContrast.contrastRatio(effContentCard, effContainerCard) >= chromeFloor &&
                    ColorContrast.contrastRatio(effContentSurface, effContainerSurface) >= chromeFloor
            }
            if (canPreserveExplicitDisabled) {
                disabledContainerColor to disabledContentColor
            } else if (disabledContainerIsM3Default) {
                nonFilledDefaultDisabledFallback ?: (
                    Color.Transparent to ColorContrast.ensureMinContrastAgainstBoth(
                        fg = ColorContrast.blend(opaqueOverBackground(rawEnabledContent, surfaceOpaque), surfaceOpaque, 0.32f),
                        bg1 = cardSurfaceOpaque,
                        bg2 = surfaceOpaque,
                        minRatio = chromeFloor,
                    )
                    )
            } else {
                val calibratedContainer = opaqueOverBackground(disabledContainerColor, cardSurfaceOpaque)
                val calibratedContent = ColorContrast.ensureMinContrast(
                    fg = ColorContrast.blend(
                        opaqueOverBackground(rawEnabledContent, calibratedContainer),
                        calibratedContainer,
                        0.32f,
                    ),
                    bg = calibratedContainer,
                    minRatio = chromeFloor,
                )
                calibratedContainer to calibratedContent
            }
        }
    }
}

/**
 * Calibrates caller-supplied [ButtonColors] so enabled colors are preserved on non-gloss themes,
 * [SurfaceTreatment.GLOSS] buttons maintain [ColorContrast.textFloor] readability via
 * [ColorContrast.bestOnGlossedColor], and uncalibrated Material 3 disabled defaults (or overrides
 * failing [ColorContrast.chromeFloor]) are replaced with calibrated disabled colors.
 * Pure Kotlin / Compose Color math with zero Android framework calls for exhaustive JVM testing.
 */
fun calibrateThemedButtonColors(
    colors: ButtonColors,
    variant: ThemedButtonVariant,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme, highContrast = look.highContrast),
): ButtonColors {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val cardSurfaceOpaque = opaqueOverBackground(look.cardSurface, surfaceOpaque)
    val fallbackContent = when (variant) {
        ThemedButtonVariant.PRIMARY -> look.primaryButtonContent
        ThemedButtonVariant.TONAL -> look.tonalButtonContent
        ThemedButtonVariant.OUTLINED -> look.outlinedButtonContent
        ThemedButtonVariant.TEXT -> look.textButtonContent
    }
    val enabledContainer = colors.containerColor
    val isFilled = enabledContainer != Color.Unspecified && enabledContainer != Color.Transparent && enabledContainer.alpha > 0f
    val rawEnabledContent = if (colors.contentColor == Color.Unspecified) fallbackContent else colors.contentColor
    val resolvedEnabledContent = if (look.surfaceTreatment == SurfaceTreatment.GLOSS && isFilled) {
        val glossBase = opaqueOverBackground(enabledContainer, cardSurfaceOpaque)
        ColorContrast.bestOnGlossedColor(
            base = glossBase,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = rawEnabledContent,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.textFloor(stateTokens.highContrast),
        )
    } else {
        colors.contentColor
    }

    val (resolvedDisabledContainer, resolvedDisabledContent) = calibrateDisabledControlColors(
        enabledContainer = enabledContainer,
        rawEnabledContent = rawEnabledContent,
        disabledContainerColor = colors.disabledContainerColor,
        disabledContentColor = colors.disabledContentColor,
        isFilled = isFilled,
        surfaceOpaque = surfaceOpaque,
        cardSurfaceOpaque = cardSurfaceOpaque,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
        treatAlphaTintedEnabledContainerAsDefault = false,
        nonFilledDefaultDisabledFallback = null,
    )

    return colors.copy(
        containerColor = enabledContainer,
        contentColor = resolvedEnabledContent,
        disabledContainerColor = resolvedDisabledContainer,
        disabledContentColor = resolvedDisabledContent,
    )
}

/**
 * Calibrates caller-supplied [IconButtonColors] so enabled colors are preserved (with
 * [SurfaceTreatment.GLOSS] buttons meeting [ColorContrast.textFloor]) while uncalibrated Material 3
 * disabled defaults (or disabled overrides failing [ColorContrast.chromeFloor]) are replaced with
 * calibrated colors derived from [ThemedControlStateTokens].
 */
fun calibrateThemedIconButtonColors(
    colors: IconButtonColors,
    isFilledTonal: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme, highContrast = look.highContrast),
): IconButtonColors {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val cardSurfaceOpaque = opaqueOverBackground(look.cardSurface, surfaceOpaque)
    val enabledContainer = colors.containerColor
    val hasFilledContainer = enabledContainer != Color.Unspecified &&
        enabledContainer != Color.Transparent &&
        enabledContainer.alpha > 0f
    val rawEnabledContent = if (colors.contentColor == Color.Unspecified) {
        if (isFilledTonal) colorScheme.onSecondaryContainer else colorScheme.onSurface
    } else {
        colors.contentColor
    }
    val resolvedEnabledContent = if (look.surfaceTreatment == SurfaceTreatment.GLOSS && hasFilledContainer) {
        val glossBase = opaqueOverBackground(enabledContainer, cardSurfaceOpaque)
        ColorContrast.bestOnGlossedColor(
            base = glossBase,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = rawEnabledContent,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.textFloor(stateTokens.highContrast),
        )
    } else {
        colors.contentColor
    }

    val nonFilledDefaultDisabledFallback = if (isFilledTonal) {
        stateTokens.filledTonalIconButtonDisabledContainerColor to stateTokens.filledTonalIconButtonDisabledContentColor
    } else {
        stateTokens.iconButtonDisabledContainerColor to stateTokens.iconButtonDisabledContentColor
    }
    val (resolvedDisabledContainer, resolvedDisabledContent) = calibrateDisabledControlColors(
        enabledContainer = enabledContainer,
        rawEnabledContent = rawEnabledContent,
        disabledContainerColor = colors.disabledContainerColor,
        disabledContentColor = colors.disabledContentColor,
        isFilled = hasFilledContainer,
        surfaceOpaque = surfaceOpaque,
        cardSurfaceOpaque = cardSurfaceOpaque,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
        treatAlphaTintedEnabledContainerAsDefault = true,
        nonFilledDefaultDisabledFallback = nonFilledDefaultDisabledFallback,
    )

    return colors.copy(
        containerColor = enabledContainer,
        contentColor = resolvedEnabledContent,
        disabledContainerColor = resolvedDisabledContainer,
        disabledContentColor = resolvedDisabledContent,
    )
}

fun resolveThemedFilledTonalIconButtonColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme, highContrast = look.highContrast),
): IconButtonColors {
    val containerColor = colorScheme.secondaryContainer
    val contentColor = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        ColorContrast.bestOnGlossedColor(
            base = containerColor,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = colorScheme.onSecondaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.textFloor(stateTokens.highContrast),
        )
    } else {
        colorScheme.onSecondaryContainer
    }
    return IconButtonColors(
        containerColor = containerColor,
        contentColor = contentColor,
        disabledContainerColor = stateTokens.filledTonalIconButtonDisabledContainerColor,
        disabledContentColor = stateTokens.filledTonalIconButtonDisabledContentColor,
    )
}
