package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

@Composable
internal fun resolveThemedButtonColors(
    variant: ThemedButtonVariant,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme),
): ButtonColors {
    val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS
    val glossHighlight = if (isGloss) {
        if (ColorContrast.relativeLuminance(colorScheme.surface) > 0.35) {
            colorScheme.surfaceContainerLowest
        } else {
            colorScheme.onSurface
        }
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
                    minRatio = ColorContrast.WCAG_AA_TEXT,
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
                    minRatio = ColorContrast.WCAG_AA_TEXT,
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

internal fun resolveThemedOutlinedButtonBorder(
    enabled: Boolean,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
): BorderStroke? = if (isRetroBevel) {
    null
} else {
    BorderStroke(
        width = look.controlBorderWidth,
        color = if (enabled) {
            look.outlinedButtonBorder
        } else {
            stateTokens.buttonOutlinedDisabledBorderColor
        },
    )
}
