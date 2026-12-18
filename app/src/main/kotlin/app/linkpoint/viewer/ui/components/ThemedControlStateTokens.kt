package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Contrast-verified error, disabled, and selected visual state tokens derived from
 * [ResolvedLook] and Material 3 [ColorScheme].
 *
 * Pure Kotlin / Compose Color math with zero Android framework dependencies so every token
 * can be exhaustively verified across all 64 palettes × 21 layout packs on the JVM.
 */
@Immutable
data class ThemedControlStateTokens(
    val errorInputContainer: Color,
    val errorInputBorder: Color,
    val errorInputLabel: Color,
    val errorInputText: Color,
    val errorInputPlaceholder: Color,
    val errorInputLeadingIcon: Color,
    val errorInputTrailingIcon: Color,
    val errorInputSupportingText: Color,
    val errorInputCursor: Color,
    val disabledInputContainer: Color,
    val disabledInputBorder: Color,
    val disabledInputText: Color,
    val disabledInputLabel: Color,
    val disabledInputPlaceholder: Color,
    val disabledInputIcon: Color,
    val disabledInputSupportingText: Color,
    val selectedContainerColor: Color,
    val selectedContentColor: Color,
    val selectedIndicatorColor: Color,
    val disabledMenuItemContentColor: Color,
    val disabledControlAlpha: Float = DISABLED_CONTROL_ALPHA,
) {
    companion object {
        /** Shared disabled alpha used by skin-native controls and [Modifier.themedEnabledState]. */
        const val DISABLED_CONTROL_ALPHA: Float = 0.45f

        /** Shared disabled content/container alpha aligned with Material 3 disabled surfaces. */
        const val DISABLED_CONTENT_ALPHA: Float = 0.38f

        internal const val MIN_DISABLED_BORDER_CONTRAST: Double = 1.5
    }
}

/**
 * Computes contrast-verified error, disabled, and selected control state tokens from [look]
 * and [colorScheme].
 */
fun resolveThemedControlStateTokens(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): ThemedControlStateTokens {
    val opaqueSurface = colorScheme.surface.copy(alpha = 1f)
    val errorInputContainer = if (look.inputContainer.alpha < 0.99f) {
        ColorContrast.blend(opaqueSurface, look.inputContainer.copy(alpha = 1f), look.inputContainer.alpha)
    } else {
        look.inputContainer
    }
    val errorInputBorder = ColorContrast.ensureMinContrast(
        colorScheme.error,
        errorInputContainer,
        ColorContrast.WCAG_AA_CHROME,
    )
    val errorInputLabel = ColorContrast.ensureMinContrast(
        colorScheme.error,
        errorInputContainer,
        ColorContrast.WCAG_AA_TEXT,
    )
    val errorInputSupportingText = ColorContrast.ensureMinContrastAgainstAll(
        colorScheme.error,
        listOf(errorInputContainer, opaqueSurface),
        ColorContrast.WCAG_AA_TEXT,
    )
    val errorInputText = ColorContrast.ensureMinContrast(
        look.inputTextColor,
        errorInputContainer,
        ColorContrast.WCAG_AA_TEXT,
    )
    val errorInputPlaceholder = ColorContrast.ensureMinContrast(
        look.inputPlaceholderColor,
        errorInputContainer,
        ColorContrast.WCAG_AA_TEXT,
    )
    val errorInputLeadingIcon = errorInputPlaceholder
    val errorInputTrailingIcon = errorInputLabel
    val errorInputCursor = errorInputBorder

    val disabledInputContainer = ColorContrast.blend(
        errorInputContainer,
        colorScheme.surfaceContainerHigh.copy(alpha = 1f),
        0.30f,
    )
    val disabledInputBorder = ColorContrast.ensureMinContrast(
        ColorContrast.blend(look.inputUnfocusedBorder, disabledInputContainer, 0.45f),
        disabledInputContainer,
        ThemedControlStateTokens.MIN_DISABLED_BORDER_CONTRAST,
    )
    val disabledInputText = ColorContrast.ensureMinContrast(
        ColorContrast.blend(look.inputTextColor, disabledInputContainer, 0.38f),
        disabledInputContainer,
        ColorContrast.WCAG_AA_CHROME,
    )
    val disabledInputLabel = ColorContrast.ensureMinContrast(
        ColorContrast.blend(look.inputPlaceholderColor, disabledInputContainer, 0.32f),
        disabledInputContainer,
        ColorContrast.WCAG_AA_CHROME,
    )
    val disabledInputPlaceholder = ColorContrast.ensureMinContrast(
        ColorContrast.blend(look.inputPlaceholderColor, disabledInputContainer, 0.35f),
        disabledInputContainer,
        ColorContrast.WCAG_AA_CHROME,
    )
    val disabledInputIcon = disabledInputLabel
    val disabledInputSupportingText = ColorContrast.ensureMinContrast(
        ColorContrast.blend(look.inputPlaceholderColor, opaqueSurface, 0.35f),
        opaqueSurface,
        ColorContrast.WCAG_AA_CHROME,
    )

    val opaquePanel = if (look.panelSurface.alpha < 0.99f) {
        ColorContrast.blend(opaqueSurface, look.panelSurface.copy(alpha = 1f), look.panelSurface.alpha)
    } else {
        look.panelSurface
    }
    val primaryTintCandidate = ColorContrast.blend(
        opaquePanel,
        colorScheme.primaryContainer.copy(alpha = 1f),
        0.65f,
    )
    val selectedContainerColor = if (
        primaryTintCandidate != opaquePanel &&
        ColorContrast.contrastRatio(primaryTintCandidate, opaquePanel) >= 1.15
    ) {
        primaryTintCandidate
    } else {
        val accentTint = ColorContrast.blend(opaquePanel, colorScheme.primary.copy(alpha = 1f), 0.24f)
        if (accentTint != opaquePanel) {
            accentTint
        } else {
            ColorContrast.blend(opaquePanel, colorScheme.onSurface.copy(alpha = 1f), 0.18f)
        }
    }
    val selectedContentColor = ColorContrast.bestOnColor(
        selectedContainerColor,
        colorScheme.onPrimaryContainer,
        colorScheme.onSurface,
        ColorContrast.WCAG_AA_TEXT,
    )
    val selectedIndicatorColor = ColorContrast.ensureMinContrast(
        colorScheme.primary,
        selectedContainerColor,
        ColorContrast.WCAG_AA_CHROME,
    )
    val disabledMenuItemContentColor = ColorContrast.ensureMinContrast(
        ColorContrast.blend(colorScheme.onSurface, opaquePanel, 0.45f),
        opaquePanel,
        ColorContrast.WCAG_AA_CHROME,
    )

    return ThemedControlStateTokens(
        errorInputContainer = errorInputContainer,
        errorInputBorder = errorInputBorder,
        errorInputLabel = errorInputLabel,
        errorInputText = errorInputText,
        errorInputPlaceholder = errorInputPlaceholder,
        errorInputLeadingIcon = errorInputLeadingIcon,
        errorInputTrailingIcon = errorInputTrailingIcon,
        errorInputSupportingText = errorInputSupportingText,
        errorInputCursor = errorInputCursor,
        disabledInputContainer = disabledInputContainer,
        disabledInputBorder = disabledInputBorder,
        disabledInputText = disabledInputText,
        disabledInputLabel = disabledInputLabel,
        disabledInputPlaceholder = disabledInputPlaceholder,
        disabledInputIcon = disabledInputIcon,
        disabledInputSupportingText = disabledInputSupportingText,
        selectedContainerColor = selectedContainerColor,
        selectedContentColor = selectedContentColor,
        selectedIndicatorColor = selectedIndicatorColor,
        disabledMenuItemContentColor = disabledMenuItemContentColor,
    )
}

/**
 * Builds Material 3 [OutlinedTextFieldDefaults.colors] with full focused, unfocused, error,
 * and disabled color slots sourced from [look] and [resolveThemedControlStateTokens].
 */
@Composable
internal fun themedTextFieldColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): TextFieldColors {
    val tokens = resolveThemedControlStateTokens(look = look, colorScheme = colorScheme)
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = look.inputContainer,
        unfocusedContainerColor = look.inputContainer,
        disabledContainerColor = tokens.disabledInputContainer,
        errorContainerColor = tokens.errorInputContainer,
        focusedBorderColor = look.inputFocusedBorder,
        unfocusedBorderColor = look.inputUnfocusedBorder,
        disabledBorderColor = tokens.disabledInputBorder,
        errorBorderColor = tokens.errorInputBorder,
        focusedTextColor = look.inputTextColor,
        unfocusedTextColor = look.inputTextColor,
        disabledTextColor = tokens.disabledInputText,
        errorTextColor = tokens.errorInputText,
        focusedPlaceholderColor = look.inputPlaceholderColor,
        unfocusedPlaceholderColor = look.inputPlaceholderColor,
        disabledPlaceholderColor = tokens.disabledInputPlaceholder,
        errorPlaceholderColor = tokens.errorInputPlaceholder,
        focusedLabelColor = look.inputFocusedBorder,
        unfocusedLabelColor = look.inputPlaceholderColor,
        disabledLabelColor = tokens.disabledInputLabel,
        errorLabelColor = tokens.errorInputLabel,
        focusedLeadingIconColor = look.inputPlaceholderColor,
        unfocusedLeadingIconColor = look.inputPlaceholderColor,
        disabledLeadingIconColor = tokens.disabledInputIcon,
        errorLeadingIconColor = tokens.errorInputLeadingIcon,
        focusedTrailingIconColor = look.inputPlaceholderColor,
        unfocusedTrailingIconColor = look.inputPlaceholderColor,
        disabledTrailingIconColor = tokens.disabledInputIcon,
        errorTrailingIconColor = tokens.errorInputTrailingIcon,
        focusedSupportingTextColor = look.inputPlaceholderColor,
        unfocusedSupportingTextColor = look.inputPlaceholderColor,
        disabledSupportingTextColor = tokens.disabledInputSupportingText,
        errorSupportingTextColor = tokens.errorInputSupportingText,
        cursorColor = look.inputFocusedBorder,
        errorCursorColor = tokens.errorInputCursor,
    )
}

/** Returns the alpha applied by [Modifier.themedEnabledState] for the given [enabled] flag. */
internal fun resolveThemedEnabledStateAlpha(enabled: Boolean): Float = if (enabled) 1f else ThemedControlStateTokens.DISABLED_CONTROL_ALPHA

/**
 * Applies the shared disabled visual treatment consistently to custom interactive rows and
 * surfaces without altering TalkBack semantics, focus rings, touch targets, or audio cues.
 */
fun Modifier.themedEnabledState(enabled: Boolean): Modifier = if (enabled) this else this.alpha(resolveThemedEnabledStateAlpha(enabled = false))
