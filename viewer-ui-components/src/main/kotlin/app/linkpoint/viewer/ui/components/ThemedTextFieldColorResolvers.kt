package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens

internal val HIGH_CONTRAST_FOCUS_BORDER_DELTA = 0.5.dp

@Immutable
data class ThemedTextFieldOutlineBorderThickness(
    val unfocused: Dp,
    val focused: Dp,
)

/**
 * Pure helper resolving the active border thickness for a themed text field from [look],
 * [highContrast], [isFocused], [isHovered], and [isError].
 *
 * Under High Contrast mode (`highContrast || look.highContrast`), resting thickness is at least
 * `2.dp` and focused or error thickness is guaranteed to exceed the resting thickness by at least
 * `0.5.dp`.
 */
fun resolveThemedTextFieldBorderThickness(
    look: ResolvedLook,
    highContrast: Boolean = look.highContrast,
    isFocused: Boolean = false,
    isHovered: Boolean = false,
    isError: Boolean = false,
    restingBaseWidth: Dp = look.controlBorderWidth,
    focusedBaseWidth: Dp = OutlinedTextFieldDefaults.FocusedBorderThickness,
): Dp {
    val effectiveHighContrast = highContrast || look.highContrast
    val resting = if (effectiveHighContrast) {
        restingBaseWidth.coerceAtLeast(2.dp)
    } else {
        restingBaseWidth.coerceAtLeast(OutlinedTextFieldDefaults.UnfocusedBorderThickness)
    }
    val focused = if (effectiveHighContrast) {
        maxOf(focusedBaseWidth, resting + HIGH_CONTRAST_FOCUS_BORDER_DELTA)
    } else {
        maxOf(focusedBaseWidth, resting)
    }
    return when {
        isError || isFocused -> focused
        isHovered -> resting
        else -> resting
    }
}

fun resolveThemedTextFieldOutlineBorderThickness(
    look: ResolvedLook,
    highContrast: Boolean = look.highContrast,
): ThemedTextFieldOutlineBorderThickness = ThemedTextFieldOutlineBorderThickness(
    unfocused = resolveThemedTextFieldBorderThickness(
        look = look,
        highContrast = highContrast,
        isFocused = false,
        isHovered = false,
        isError = false,
    ),
    focused = resolveThemedTextFieldBorderThickness(
        look = look,
        highContrast = highContrast,
        isFocused = true,
        isHovered = false,
        isError = false,
    ),
)

@Immutable
data class MacAquaTextFieldColors(
    val containerColor: Color,
    val disabledContainerColor: Color,
    val errorContainerColor: Color,
    val innerShadowColor: Color,
    val bottomCatchlightColor: Color,
    val unfocusedBorderColor: Color,
    val focusedBorderColor: Color,
    val disabledBorderColor: Color,
    val errorBorderColor: Color,
    val focusHaloColor: Color,
    val errorFocusHaloColor: Color,
    val textColor: Color,
    val disabledTextColor: Color,
    val errorTextColor: Color,
    val focusedLabelColor: Color,
    val unfocusedLabelColor: Color,
    val disabledLabelColor: Color,
    val errorLabelColor: Color,
    val placeholderColor: Color,
    val disabledPlaceholderColor: Color,
    val errorPlaceholderColor: Color,
    val supportingTextColor: Color,
    val disabledSupportingTextColor: Color,
    val errorSupportingTextColor: Color,
    val leadingIconColor: Color,
    val trailingIconColor: Color,
    val disabledIconColor: Color,
    val errorIconColor: Color,
    val cursorColor: Color,
    val errorCursorColor: Color,
)

/**
 * Pure WCAG-checked color resolver for Mac OS X Aqua recessed text-field wells.
 *
 * Derives container, border, focus halo, text, label, placeholder, supporting, and error colors
 * while enforcing [MacAquaAccessibilityPolicy.textFloor] (4.5:1 standard / 7.0:1 high-contrast)
 * for text and [MacAquaAccessibilityPolicy.chromeFloor] (3.0:1 standard / 4.5:1 high-contrast)
 * for borders, focus halos, icons, and disabled chrome. When [highContrast] is `true` or
 * [glassEnabled] is `false`, returns opaque flat container fills, suppresses translucent inner
 * shadows/catchlights, and renders opaque focus rings.
 */
fun resolveMacAquaTextFieldColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    glassEnabled: Boolean,
    highContrast: Boolean,
): MacAquaTextFieldColors {
    val policy = MacAquaAccessibilityPolicy.from(
        highContrast = highContrast,
        glassEnabled = glassEnabled,
    )
    val textFloor = policy.textFloor
    val chromeFloor = policy.chromeFloor
    val allowSpecular = policy.allowGelSpecular
    val stateTokens = ThemedControlStateTokens.resolve(look, colorScheme, highContrast = highContrast)
    val hostSurface = colorScheme.surface.copy(alpha = 1f)

    val containerColor = if (look.isLight) {
        colorScheme.surfaceContainerLowest.copy(alpha = 1f)
    } else {
        ColorContrast.blend(
            colorScheme.surfaceContainerLowest.copy(alpha = 1f),
            colorScheme.surfaceContainerLow.copy(alpha = 1f),
            0.25f,
        )
    }
    val disabledContainerColor = stateTokens.disabledContainerColor.copy(alpha = 1f)
    val errorContainerColor = ColorContrast.blend(
        containerColor,
        stateTokens.errorContainerColor.copy(alpha = 1f),
        if (highContrast) 0.16f else 0.24f,
    )

    val innerShadowColor = if (allowSpecular) {
        colorScheme.scrim.copy(alpha = if (look.isLight) 0.14f else 0.26f)
    } else {
        Color.Transparent
    }
    val bottomCatchlightColor = if (allowSpecular) {
        specularHighlight.copy(alpha = if (look.isLight) 0.35f else 0.14f)
    } else {
        Color.Transparent
    }

    val unfocusedBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = look.inputUnfocusedBorder.copy(alpha = 1f),
        bg1 = containerColor,
        bg2 = hostSurface,
        minRatio = chromeFloor,
    )
    val focusedBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.primary.copy(alpha = 1f),
        bg1 = containerColor,
        bg2 = hostSurface,
        minRatio = chromeFloor,
    )
    val disabledBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = stateTokens.disabledBorderColor.copy(alpha = 1f),
        bg1 = disabledContainerColor,
        bg2 = hostSurface,
        minRatio = chromeFloor,
    )
    val errorBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = stateTokens.errorBorderColor.copy(alpha = 1f),
        bg1 = errorContainerColor,
        bg2 = hostSurface,
        minRatio = chromeFloor,
    )

    val focusHaloBase = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = chromeFloor,
    )
    val focusHaloColor = if (allowSpecular) {
        focusHaloBase.copy(alpha = 0.36f)
    } else {
        focusHaloBase
    }
    val errorFocusHaloBase = ColorContrast.ensureMinContrast(
        fg = stateTokens.errorBorderColor.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = chromeFloor,
    )
    val errorFocusHaloColor = if (allowSpecular) {
        errorFocusHaloBase.copy(alpha = 0.36f)
    } else {
        errorFocusHaloBase
    }

    val textColor = ColorContrast.ensureMinContrast(
        fg = look.inputTextColor.copy(alpha = 1f),
        bg = containerColor,
        minRatio = textFloor,
    )
    val disabledTextColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.disabledTextColor.copy(alpha = 1f),
        bg = disabledContainerColor,
        minRatio = chromeFloor,
    )
    val errorTextColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.errorTextColor.copy(alpha = 1f),
        bg = errorContainerColor,
        minRatio = textFloor,
    )

    val focusedLabelColor = ColorContrast.ensureMinContrast(
        fg = look.inputFocusedLabelColor.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = textFloor,
    )
    val unfocusedLabelColor = ColorContrast.ensureMinContrast(
        fg = look.inputTextColor.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = textFloor,
    )
    val disabledLabelColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.disabledLabelColor.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = chromeFloor,
    )
    val errorLabelColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.errorLabelColor.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = textFloor,
    )

    val placeholderColor = ColorContrast.ensureMinContrast(
        fg = look.inputPlaceholderColor.copy(alpha = 1f),
        bg = containerColor,
        minRatio = textFloor,
    )
    val disabledPlaceholderColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.disabledPlaceholderColor.copy(alpha = 1f),
        bg = disabledContainerColor,
        minRatio = chromeFloor,
    )
    val errorPlaceholderColor = ColorContrast.ensureMinContrast(
        fg = look.inputPlaceholderColor.copy(alpha = 1f),
        bg = errorContainerColor,
        minRatio = textFloor,
    )

    val supportingTextColor = ColorContrast.ensureMinContrast(
        fg = look.inputSupportingTextColor.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = textFloor,
    )
    val disabledSupportingTextColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.disabledSupportingTextColor.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = chromeFloor,
    )
    val errorSupportingTextColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.errorSupportingTextColor.copy(alpha = 1f),
        bg = hostSurface,
        minRatio = textFloor,
    )

    val leadingIconColor = ColorContrast.ensureMinContrast(
        fg = look.inputPlaceholderColor.copy(alpha = 1f),
        bg = containerColor,
        minRatio = chromeFloor,
    )
    val disabledIconColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.disabledLeadingIconColor.copy(alpha = 1f),
        bg = disabledContainerColor,
        minRatio = chromeFloor,
    )
    val errorIconColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.errorLeadingIconColor.copy(alpha = 1f),
        bg = errorContainerColor,
        minRatio = chromeFloor,
    )

    val cursorColor = ColorContrast.ensureMinContrast(
        fg = focusedBorderColor,
        bg = containerColor,
        minRatio = chromeFloor,
    )
    val errorCursorColor = ColorContrast.ensureMinContrast(
        fg = stateTokens.errorCursorColor.copy(alpha = 1f),
        bg = errorContainerColor,
        minRatio = chromeFloor,
    )

    return MacAquaTextFieldColors(
        containerColor = containerColor,
        disabledContainerColor = disabledContainerColor,
        errorContainerColor = errorContainerColor,
        innerShadowColor = innerShadowColor,
        bottomCatchlightColor = bottomCatchlightColor,
        unfocusedBorderColor = unfocusedBorderColor,
        focusedBorderColor = focusedBorderColor,
        disabledBorderColor = disabledBorderColor,
        errorBorderColor = errorBorderColor,
        focusHaloColor = focusHaloColor,
        errorFocusHaloColor = errorFocusHaloColor,
        textColor = textColor,
        disabledTextColor = disabledTextColor,
        errorTextColor = errorTextColor,
        focusedLabelColor = focusedLabelColor,
        unfocusedLabelColor = unfocusedLabelColor,
        disabledLabelColor = disabledLabelColor,
        errorLabelColor = errorLabelColor,
        placeholderColor = placeholderColor,
        disabledPlaceholderColor = disabledPlaceholderColor,
        errorPlaceholderColor = errorPlaceholderColor,
        supportingTextColor = supportingTextColor,
        disabledSupportingTextColor = disabledSupportingTextColor,
        errorSupportingTextColor = errorSupportingTextColor,
        leadingIconColor = leadingIconColor,
        trailingIconColor = leadingIconColor,
        disabledIconColor = disabledIconColor,
        errorIconColor = errorIconColor,
        cursorColor = cursorColor,
        errorCursorColor = errorCursorColor,
    )
}

fun resolveRetroBevelLabelColor(
    colors: TextFieldColors,
    enabled: Boolean,
    isError: Boolean,
    isFocused: Boolean,
): Color = when {
    !enabled -> colors.disabledLabelColor
    isError -> colors.errorLabelColor
    isFocused -> colors.focusedLabelColor
    else -> colors.unfocusedLabelColor
}

fun resolveRetroBevelSupportingTextColor(
    colors: TextFieldColors,
    enabled: Boolean,
    isError: Boolean,
    isFocused: Boolean,
): Color = when {
    !enabled -> colors.disabledSupportingTextColor
    isError -> colors.errorSupportingTextColor
    isFocused -> colors.focusedSupportingTextColor
    else -> colors.unfocusedSupportingTextColor
}

/**
 * Resolves the effective [Shape] for [ThemedTextField] from [look] and the caller's line configuration.
 * Multi-line fields (`!singleLine && (minLines > 1 || maxLines > 1)`) use [ResolvedLook.multilineInputShape]
 * so tall LCARS editors keep bounded trailing corners clear of text, while single-line inputs preserve
 * [ResolvedLook.inputShape].
 */
fun resolveThemedTextFieldShape(
    look: ResolvedLook,
    explicitShape: Shape?,
    singleLine: Boolean,
    minLines: Int,
    maxLines: Int,
): Shape = explicitShape ?: if (!singleLine && (minLines > 1 || maxLines > 1)) {
    look.multilineInputShape
} else {
    look.inputShape
}

/**
 * Resolves the inset depth needed for a retro sunken input well's inner focus or error indicator
 * to clear the bevel rings drawn by [Modifier.sunkenWellBevel], including High Contrast stroke
 * expansion from [resolveBevel3DStrokeWidth].
 */
fun resolveRetroTextFieldBevelInset(
    retroBevel: RetroControlBevelTokens,
    highContrast: Boolean = false,
): Dp {
    val bevelStroke = resolveBevel3DStrokeWidth(
        retroBevel.thickness.coerceAtMost(1.5.dp),
        highContrast,
    )
    return if (retroBevel.doubleBevel) bevelStroke * 2 else bevelStroke
}

@Composable
fun resolveThemedTextFieldColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    useFrostedGlass: Boolean = false,
    forceOpaqueContainer: Boolean = false,
    useNestedFrostedInset: Boolean = false,
    isHovered: Boolean = false,
): TextFieldColors {
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val stateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
        highContrast = highContrast,
    )
    val frostedStateColors = if (useFrostedGlass) {
        resolveFrostedTextFieldStateColors(
            look = look,
            stateTokens = stateTokens,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val nestedInputText = if (useNestedFrostedInset) {
        calibrateNestedFrostedForeground(look.inputTextColor, look, colorScheme, look.isLight)
    } else {
        look.inputTextColor
    }
    val nestedPlaceholder = if (useNestedFrostedInset) {
        calibrateNestedFrostedForeground(look.inputPlaceholderColor, look, colorScheme, look.isLight)
    } else {
        look.inputPlaceholderColor
    }
    val nestedFocusedLabel = if (useNestedFrostedInset) {
        calibrateNestedFrostedForeground(look.inputFocusedLabelColor, look, colorScheme, look.isLight)
    } else {
        look.inputFocusedLabelColor
    }
    val nestedSupporting = if (useNestedFrostedInset) {
        calibrateNestedFrostedForeground(look.inputSupportingTextColor, look, colorScheme, look.isLight)
    } else {
        look.inputSupportingTextColor
    }
    val suppressFlatOutline = look.retroControlBevel.enabled ||
        useFrostedGlass ||
        (look.look.card == CardStyle.TONAL && !look.highContrast)
    val focusedContainer = when {
        useFrostedGlass -> Color.Transparent
        forceOpaqueContainer -> look.inputContainer.copy(alpha = 1f)
        else -> look.inputContainer
    }
    val unfocusedContainer = when {
        useFrostedGlass -> Color.Transparent

        isHovered -> {
            val blended = stateTokens.hoveredSurfaceOverlayColor.compositeOver(focusedContainer)
            if (forceOpaqueContainer) blended.copy(alpha = 1f) else blended
        }

        else -> focusedContainer
    }
    val unfocusedBorder = when {
        useFrostedGlass -> Color.Transparent
        isHovered && look.shouldDrawInteractiveBorder() -> stateTokens.hoveredBorderColor
        suppressFlatOutline -> Color.Transparent
        else -> look.inputUnfocusedBorder
    }
    val disabledContainer = when {
        useFrostedGlass -> Color.Transparent
        forceOpaqueContainer -> stateTokens.disabledContainerColor.copy(alpha = 1f)
        else -> stateTokens.disabledContainerColor
    }
    val errorContainer = when {
        useFrostedGlass -> Color.Transparent
        forceOpaqueContainer -> stateTokens.errorContainerColor.copy(alpha = 1f)
        else -> stateTokens.errorContainerColor
    }
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = focusedContainer,
        unfocusedContainerColor = unfocusedContainer,
        disabledContainerColor = disabledContainer,
        errorContainerColor = errorContainer,
        focusedBorderColor = if (useFrostedGlass) Color.Transparent else look.inputFocusedBorder,
        unfocusedBorderColor = unfocusedBorder,
        disabledBorderColor = if (suppressFlatOutline) Color.Transparent else stateTokens.disabledBorderColor,
        errorBorderColor = if (useFrostedGlass) Color.Transparent else stateTokens.errorBorderColor,
        focusedTextColor = nestedInputText,
        unfocusedTextColor = nestedInputText,
        disabledTextColor = frostedStateColors?.disabledTextColor ?: stateTokens.disabledTextColor,
        errorTextColor = frostedStateColors?.errorTextColor ?: stateTokens.errorTextColor,
        focusedPlaceholderColor = nestedPlaceholder,
        unfocusedPlaceholderColor = nestedPlaceholder,
        disabledPlaceholderColor = frostedStateColors?.disabledPlaceholderColor ?: stateTokens.disabledPlaceholderColor,
        errorPlaceholderColor = frostedStateColors?.errorPlaceholderColor ?: stateTokens.errorPlaceholderColor,
        focusedLabelColor = nestedFocusedLabel,
        unfocusedLabelColor = nestedPlaceholder,
        disabledLabelColor = frostedStateColors?.disabledLabelColor ?: stateTokens.disabledLabelColor,
        errorLabelColor = frostedStateColors?.errorLabelColor ?: stateTokens.errorLabelColor,
        focusedLeadingIconColor = nestedPlaceholder,
        unfocusedLeadingIconColor = nestedPlaceholder,
        disabledLeadingIconColor = frostedStateColors?.disabledLeadingIconColor ?: stateTokens.disabledLeadingIconColor,
        errorLeadingIconColor = frostedStateColors?.errorLeadingIconColor ?: stateTokens.errorLeadingIconColor,
        focusedTrailingIconColor = nestedPlaceholder,
        unfocusedTrailingIconColor = nestedPlaceholder,
        disabledTrailingIconColor = frostedStateColors?.disabledTrailingIconColor ?: stateTokens.disabledTrailingIconColor,
        errorTrailingIconColor = frostedStateColors?.errorTrailingIconColor ?: stateTokens.errorTrailingIconColor,
        focusedSupportingTextColor = nestedSupporting,
        unfocusedSupportingTextColor = nestedSupporting,
        disabledSupportingTextColor = frostedStateColors?.disabledSupportingTextColor
            ?: stateTokens.disabledSupportingTextColor,
        errorSupportingTextColor = frostedStateColors?.errorSupportingTextColor ?: stateTokens.errorSupportingTextColor,
        cursorColor = look.inputFocusedBorder,
        errorCursorColor = stateTokens.errorCursorColor,
    )
}
