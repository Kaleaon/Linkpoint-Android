package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButtonColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

enum class ThemedIconButtonSurfaceKind {
    NONE,
    RETRO_BEVEL,
    FROSTED_STANDALONE_GLASS,
    FROSTED_NESTED_INSET,
    FROSTED_OPAQUE_FALLBACK,
    AQUA_PORCELAIN,
    GLOSS,
    GLOSS_NESTED_INSET,
    SKEUOMORPH_BEVEL,
    STANDARD,
}

data class ThemedIconButtonSurfaceSpec(
    val kind: ThemedIconButtonSurfaceKind,
    val baseContainer: Color,
    val effectiveColors: IconButtonColors,
    val frostedButtonSurface: FrostedControlSurfaceSpec?,
    val nestedInsetFill: Color,
    val aquaGelStyle: MacAquaButtonGelStyle?,
    val applySkeuomorphBevel: Boolean,
    val nestedAeroRimColor: Color = Color.Unspecified,
)

/**
 * Pure, JVM-testable resolver for active and tonal icon button surface treatments (`FROSTED`
 * standalone glass, nested frosted inset, and opaque fallback; `GLOSS`; `AQUA_PORCELAIN`;
 * `RETRO_BEVEL`; `SKEUOMORPH_BEVEL`; and `STANDARD`) and calibrated foreground colors.
 */
fun resolveThemedIconButtonSurfaceSpec(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    colors: IconButtonColors,
    shape: Shape,
    cornerSmall: Dp,
    enabled: Boolean,
    isPressed: Boolean,
    glassEnabled: Boolean,
    frostedMode: FrostedControlSurfaceMode,
    specularHighlight: Color,
    isLight: Boolean,
    frostedBorderColor: Color = Color.Unspecified,
    aeroMode: AeroControlSurfaceMode = resolveAeroControlSurfaceMode(
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
        inAeroGlossHost = false,
        isRetroBevel = look.usesRetroBevelChrome(),
    ),
): ThemedIconButtonSurfaceSpec {
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val baseContainer = if (enabled) colors.containerColor else colors.disabledContainerColor
    val hasContainer = baseContainer != Color.Transparent
    val useFrostedGlass = frostedMode == FrostedControlSurfaceMode.STANDALONE_GLASS && hasContainer
    val useNestedFrostedInset = frostedMode == FrostedControlSurfaceMode.NESTED_INSET && hasContainer
    val applyAquaGel = !isRetroBevel &&
        enabled &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN &&
        hasContainer &&
        baseContainer.alpha > 0f
    val applyAeroGloss = !isRetroBevel &&
        enabled &&
        aeroMode == AeroControlSurfaceMode.STANDALONE_GLOSS &&
        hasContainer &&
        baseContainer.alpha > 0f
    val applyNestedAeroInset = !isRetroBevel &&
        enabled &&
        aeroMode == AeroControlSurfaceMode.NESTED_INSET &&
        hasContainer &&
        baseContainer.alpha > 0f
    val aquaGelStyle = if (applyAquaGel) {
        resolveMacAquaButtonGelStyle(
            containerColor = baseContainer,
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = specularHighlight,
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled),
            foreground = colors.contentColor,
            alternateForeground = colorScheme.onSurface,
            pressed = isPressed,
            cornerRadius = resolveMacAquaControlCornerRadius(
                shape = shape,
                defaultShape = look.buttonShape,
                fallbackCornerRadius = cornerSmall,
            ),
        )
    } else {
        null
    }
    val frostedButtonSurface = if (!isRetroBevel && useFrostedGlass) {
        resolveFrostedControlSurface(
            baseContainer = baseContainer,
            alpha = 0.80f,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rawBorderColor = resolveFrostedIconButtonBorderColor(
                frostedBorderColor = frostedBorderColor,
                colorScheme = colorScheme,
            ),
            look = look,
            highlight = specularHighlight,
            isLight = isLight,
        )
    } else {
        null
    }
    val nestedFrostedIconButton = !isRetroBevel && useNestedFrostedInset
    val nestedAeroFill = if (applyNestedAeroInset) {
        resolveAeroNestedInsetContainerColor(
            baseContainer = baseContainer,
            hostSurface = look.cardSurface,
            fallbackSurface = colorScheme.surface,
        )
    } else {
        Color.Unspecified
    }
    val nestedAeroRimColor = if (applyNestedAeroInset) {
        resolveAeroNestedInsetRimColor(
            preferredRim = if (frostedBorderColor != Color.Unspecified) frostedBorderColor else colorScheme.primary,
            insetContainer = nestedAeroFill,
            hostSurface = look.cardSurface,
            look = look,
            specularHighlight = specularHighlight,
        )
    } else {
        Color.Unspecified
    }
    val nestedInsetFill = when {
        nestedFrostedIconButton -> resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = isLight)
        applyNestedAeroInset -> nestedAeroFill
        else -> Color.Unspecified
    }
    val isFrostedOpaqueFallback = !isRetroBevel &&
        hasContainer &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        !glassEnabled &&
        !useNestedFrostedInset
    val kind = when {
        !hasContainer -> ThemedIconButtonSurfaceKind.NONE
        isRetroBevel -> ThemedIconButtonSurfaceKind.RETRO_BEVEL
        frostedButtonSurface != null -> ThemedIconButtonSurfaceKind.FROSTED_STANDALONE_GLASS
        nestedFrostedIconButton -> ThemedIconButtonSurfaceKind.FROSTED_NESTED_INSET
        applyAeroGloss -> ThemedIconButtonSurfaceKind.GLOSS
        applyNestedAeroInset -> ThemedIconButtonSurfaceKind.GLOSS_NESTED_INSET
        aquaGelStyle != null -> ThemedIconButtonSurfaceKind.AQUA_PORCELAIN
        isFrostedOpaqueFallback -> ThemedIconButtonSurfaceKind.FROSTED_OPAQUE_FALLBACK
        isSkeuomorphBevel -> ThemedIconButtonSurfaceKind.SKEUOMORPH_BEVEL
        else -> ThemedIconButtonSurfaceKind.STANDARD
    }
    val effectiveColors = when (kind) {
        ThemedIconButtonSurfaceKind.NONE -> colors

        ThemedIconButtonSurfaceKind.RETRO_BEVEL -> colors.copy(
            containerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
        )

        ThemedIconButtonSurfaceKind.FROSTED_STANDALONE_GLASS -> colors.copy(
            containerColor = Color.Transparent,
            contentColor = frostedButtonSurface!!.calibrateForeground(
                rawForeground = colors.contentColor,
                minRatio = look.textFloor,
            ),
            disabledContainerColor = Color.Transparent,
        )

        ThemedIconButtonSurfaceKind.FROSTED_NESTED_INSET -> colors.copy(
            containerColor = nestedInsetFill,
            contentColor = calibrateNestedFrostedForeground(
                rawForeground = colors.contentColor,
                look = look,
                colorScheme = colorScheme,
                isLight = isLight,
                insetColor = nestedInsetFill,
                minRatio = look.textFloor,
            ),
            disabledContainerColor = nestedInsetFill.copy(alpha = nestedInsetFill.alpha * 0.6f),
        )

        ThemedIconButtonSurfaceKind.GLOSS -> colors.copy(
            containerColor = Color.Transparent,
            contentColor = ColorContrast.bestOnGlossedColor(
                base = baseContainer,
                highlight = specularHighlight,
                preferred = colors.contentColor,
                alternate = colorScheme.onSurface,
                minRatio = look.textFloor,
            ),
        )

        ThemedIconButtonSurfaceKind.GLOSS_NESTED_INSET -> colors.copy(
            containerColor = nestedAeroFill,
            contentColor = resolveAeroNestedInsetForeground(
                containerColor = nestedAeroFill,
                preferred = colors.contentColor,
                alternate = colorScheme.onSurface,
                look = look,
            ),
        )

        ThemedIconButtonSurfaceKind.AQUA_PORCELAIN -> colors.copy(
            containerColor = Color.Transparent,
            contentColor = aquaGelStyle!!.contentColor ?: colors.contentColor,
        )

        ThemedIconButtonSurfaceKind.FROSTED_OPAQUE_FALLBACK -> colors.copy(
            containerColor = if (colors.containerColor != Color.Transparent && colors.containerColor.alpha > 0f) {
                colors.containerColor.copy(alpha = 1f)
            } else {
                colors.containerColor
            },
            disabledContainerColor = if (colors.disabledContainerColor != Color.Transparent && colors.disabledContainerColor.alpha > 0f) {
                colors.disabledContainerColor.copy(alpha = 1f)
            } else {
                colors.disabledContainerColor
            },
        )

        ThemedIconButtonSurfaceKind.SKEUOMORPH_BEVEL,
        ThemedIconButtonSurfaceKind.STANDARD,
        -> colors
    }
    return ThemedIconButtonSurfaceSpec(
        kind = kind,
        baseContainer = baseContainer,
        effectiveColors = effectiveColors,
        frostedButtonSurface = frostedButtonSurface,
        nestedInsetFill = nestedInsetFill,
        aquaGelStyle = aquaGelStyle,
        applySkeuomorphBevel = isSkeuomorphBevel && hasContainer,
        nestedAeroRimColor = nestedAeroRimColor,
    )
}

internal data class ResolvedThemedIconButtonSurface(
    val modifier: Modifier,
    val effectiveColors: IconButtonColors,
)

@Composable
internal fun rememberThemedIconButtonSurface(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    colors: IconButtonColors,
    shape: Shape,
    enabled: Boolean,
    active: Boolean,
    interactionSource: MutableInteractionSource,
    borderColor: Color?,
    borderWidth: Dp,
    frostedBorderColor: Color,
    drawBevelRim: Boolean,
    drawStandardBackgroundInModifier: Boolean,
): ResolvedThemedIconButtonSurface {
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val frostedMode = rememberFrostedControlSurfaceMode(look = look, glassEnabled = glassEnabled)
    val aeroMode = rememberAeroControlSurfaceMode(look = look, glassEnabled = glassEnabled)
    val bevelPolarity = rememberRetroBevelPolarity(
        look = look,
        interactionSource = interactionSource,
        selectedOrChecked = active,
    )
    val needsPressedState = isSkeuomorphBevel ||
        (!isRetroBevel && enabled && look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN)
    val isPressed = if (needsPressedState) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val spec = resolveThemedIconButtonSurfaceSpec(
        look = look,
        colorScheme = colorScheme,
        colors = colors,
        shape = shape,
        cornerSmall = layout.cornerSmall,
        enabled = enabled,
        isPressed = isPressed,
        glassEnabled = glassEnabled,
        frostedMode = frostedMode,
        specularHighlight = lp.specularHighlight,
        isLight = lp.isLight,
        frostedBorderColor = frostedBorderColor,
        aeroMode = aeroMode,
    )
    val iconCornerSpec = resolveFrostedControlCornerSpec(
        shape = shape,
        defaultCornerRadius = layout.cornerLarge,
    )
    val surfaceModifier = when (spec.kind) {
        ThemedIconButtonSurfaceKind.NONE -> {
            if (isRetroBevel) {
                Modifier.retroBevelChrome(
                    look = look,
                    polarity = bevelPolarity,
                )
            } else {
                borderColor?.let { border ->
                    Modifier.applyThemedControlBorder(borderWidth, border, shape)
                } ?: Modifier
            }
        }

        ThemedIconButtonSurfaceKind.RETRO_BEVEL ->
            Modifier
                .clip(shape)
                .background(spec.baseContainer, shape)
                .retroBevelChrome(
                    look = look,
                    polarity = bevelPolarity,
                )

        ThemedIconButtonSurfaceKind.FROSTED_STANDALONE_GLASS -> {
            val frosted = spec.frostedButtonSurface!!
            Modifier
                .clip(shape)
                .liquidGlassSurface(
                    tint = frosted.effectiveTint,
                    accent = colorScheme.primary,
                    highlight = lp.specularHighlight,
                    cornerRadius = iconCornerSpec.cornerRadius,
                    isLight = frosted.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    glassEnabled = true,
                    borderColor = frosted.rimBorderColor,
                    bottomCornerRadius = iconCornerSpec.bottomCornerRadius,
                    cornerRadii = iconCornerSpec.cornerRadii,
                )
        }

        ThemedIconButtonSurfaceKind.FROSTED_NESTED_INSET -> {
            val insetBackground = if (enabled) {
                spec.effectiveColors.containerColor
            } else {
                spec.effectiveColors.disabledContainerColor
            }
            Modifier
                .clip(shape)
                .then(
                    if (drawStandardBackgroundInModifier) {
                        Modifier.background(insetBackground, shape)
                    } else {
                        Modifier
                    },
                )
                .applyThemedControlBorder(
                    border = resolveNestedFrostedIconButtonBorder(
                        frostedBorderColor = frostedBorderColor,
                        look = look,
                        colorScheme = colorScheme,
                        isLight = lp.isLight,
                        insetColor = spec.nestedInsetFill,
                    ),
                    shape = shape,
                )
        }

        ThemedIconButtonSurfaceKind.AQUA_PORCELAIN -> {
            val aqua = spec.aquaGelStyle!!
            Modifier
                .clip(shape)
                .macAquaGel(
                    base = aqua.base,
                    highlight = aqua.highlight,
                    cornerRadius = aqua.cornerRadius,
                )
                .then(
                    if (highContrast && borderColor != null) {
                        Modifier.applyThemedControlBorder(borderWidth, borderColor, shape)
                    } else {
                        Modifier
                    },
                )
        }

        ThemedIconButtonSurfaceKind.GLOSS ->
            Modifier
                .themedAeroGlossControl(
                    tint = spec.baseContainer,
                    shape = shape,
                    defaultCornerRadius = layout.cornerLarge,
                    drawRim = true,
                )
                .then(
                    if (highContrast && borderColor != null) {
                        Modifier.applyThemedControlBorder(borderWidth, borderColor, shape)
                    } else {
                        Modifier
                    },
                )

        ThemedIconButtonSurfaceKind.GLOSS_NESTED_INSET -> {
            val insetBackground = spec.effectiveColors.containerColor
            val rimColor = borderColor ?: spec.nestedAeroRimColor.takeIf { drawBevelRim && it != Color.Unspecified }
            Modifier
                .clip(shape)
                .then(
                    if (drawStandardBackgroundInModifier && insetBackground != Color.Transparent) {
                        Modifier.background(insetBackground, shape)
                    } else {
                        Modifier
                    },
                )
                .then(
                    rimColor?.let { rim ->
                        Modifier.themedBorder(
                            color = rim,
                            width = borderWidth,
                            shape = shape,
                            enforceContrast = false,
                        )
                    } ?: Modifier,
                )
        }

        ThemedIconButtonSurfaceKind.FROSTED_OPAQUE_FALLBACK,
        ThemedIconButtonSurfaceKind.SKEUOMORPH_BEVEL,
        ThemedIconButtonSurfaceKind.STANDARD,
        -> {
            val resolvedBackground = if (enabled) {
                spec.effectiveColors.containerColor
            } else {
                spec.effectiveColors.disabledContainerColor
            }
            Modifier
                .then(
                    if (drawStandardBackgroundInModifier && resolvedBackground != Color.Transparent) {
                        Modifier
                            .clip(shape)
                            .background(resolvedBackground, shape)
                    } else {
                        Modifier
                    },
                )
                .then(
                    borderColor?.let { border ->
                        Modifier.applyThemedControlBorder(borderWidth, border, shape)
                    } ?: Modifier,
                )
        }
    }.then(
        if (spec.applySkeuomorphBevel) {
            Modifier.skeuomorphRoundedBevelForShape(
                shape = shape,
                fallbackCornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                raised = !active && !isPressed,
                drawRim = drawBevelRim,
                omitBottomEdgeWhenFlat = false,
                enabled = enabled,
            )
        } else {
            Modifier
        },
    )
    return ResolvedThemedIconButtonSurface(
        modifier = surfaceModifier,
        effectiveColors = spec.effectiveColors,
    )
}
