package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

@Composable
internal fun resolveThemedButtonColors(
    variant: ThemedButtonVariant,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): ButtonColors {
    val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS
    val glossHighlight = if (isGloss) {
        ColorContrast.specularHighlightFor(colorScheme)
    } else {
        Color.Transparent
    }
    return when (variant) {
        ThemedButtonVariant.PRIMARY -> ButtonDefaults.buttonColors(
            containerColor = look.primaryButtonContainer,
            contentColor = if (isGloss) {
                ColorContrast.bestOnGlossedColor(
                    base = look.primaryButtonContainer,
                    highlight = glossHighlight,
                    preferred = look.primaryButtonContent,
                    alternate = colorScheme.onSurface,
                    minRatio = ColorContrast.textFloor(stateTokens.highContrast),
                )
            } else {
                look.primaryButtonContent
            },
            disabledContainerColor = stateTokens.buttonPrimaryDisabledContainerColor,
            disabledContentColor = stateTokens.buttonPrimaryDisabledContentColor,
        )

        ThemedButtonVariant.TONAL -> ButtonDefaults.filledTonalButtonColors(
            containerColor = look.tonalButtonContainer,
            contentColor = if (isGloss) {
                ColorContrast.bestOnGlossedColor(
                    base = look.tonalButtonContainer,
                    highlight = glossHighlight,
                    preferred = look.tonalButtonContent,
                    alternate = colorScheme.onSurface,
                    minRatio = ColorContrast.textFloor(stateTokens.highContrast),
                )
            } else {
                look.tonalButtonContent
            },
            disabledContainerColor = stateTokens.buttonTonalDisabledContainerColor,
            disabledContentColor = stateTokens.buttonTonalDisabledContentColor,
        )

        ThemedButtonVariant.OUTLINED -> ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = look.outlinedButtonContent,
            disabledContainerColor = stateTokens.buttonOutlinedDisabledContainerColor,
            disabledContentColor = stateTokens.buttonOutlinedDisabledContentColor,
        )

        ThemedButtonVariant.TEXT -> ButtonDefaults.textButtonColors(
            containerColor = Color.Transparent,
            contentColor = look.textButtonContent,
            disabledContainerColor = stateTokens.buttonTextDisabledContainerColor,
            disabledContentColor = stateTokens.buttonTextDisabledContentColor,
        )
    }
}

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
internal fun calibrateThemedButtonColors(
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
internal fun calibrateThemedIconButtonColors(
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

@Composable
internal fun resolveThemedIconButtonColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): IconButtonColors = IconButtonDefaults.iconButtonColors(
    disabledContainerColor = stateTokens.iconButtonDisabledContainerColor,
    disabledContentColor = stateTokens.iconButtonDisabledContentColor,
)

internal fun resolveThemedFilledTonalIconButtonColors(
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

@Composable
internal fun resolveThemedDropdownMenuItemColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    selected: Boolean?,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): MenuItemColors {
    val isSelected = selected == true
    val textColor = if (isSelected) {
        stateTokens.dropdownSelectedContentColor
    } else {
        stateTokens.dropdownUnselectedContentColor
    }
    val iconColor = if (isSelected) {
        stateTokens.dropdownSelectedIconColor
    } else {
        stateTokens.dropdownUnselectedContentColor
    }
    val disabledColor = if (isSelected) {
        stateTokens.dropdownSelectedDisabledContentColor
    } else {
        stateTokens.dropdownDisabledContentColor
    }
    return MenuDefaults.itemColors(
        textColor = textColor,
        leadingIconColor = iconColor,
        trailingIconColor = iconColor,
        disabledTextColor = disabledColor,
        disabledLeadingIconColor = disabledColor,
        disabledTrailingIconColor = disabledColor,
    )
}
