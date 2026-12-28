package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator

internal data class ThemedClickableSurfaceColors(
    val containerColor: Color,
    val contentColor: Color,
    val border: BorderStroke?,
)

internal fun resolveThemedClickableSurfaceColors(
    enabled: Boolean,
    color: Color,
    contentColor: Color,
    border: BorderStroke?,
    highContrast: Boolean = false,
    surfaceColor: Color = Color.Unspecified,
): ThemedClickableSurfaceColors {
    if (enabled) {
        return ThemedClickableSurfaceColors(
            containerColor = color,
            contentColor = contentColor,
            border = border,
        )
    }
    val disabledAlpha = if (highContrast) {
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
    val backdropOpaque = if (surfaceColor != Color.Unspecified) {
        surfaceColor.copy(alpha = 1f)
    } else {
        Color.Unspecified
    }
    val dimmedContainer = when {
        color == Color.Transparent -> Color.Transparent

        backdropOpaque != Color.Unspecified -> {
            val baseContainerOpaque = if (color.alpha < 1f) {
                ColorContrast.blend(backdropOpaque, color, color.alpha)
            } else {
                color.copy(alpha = 1f)
            }
            ColorContrast.blend(backdropOpaque, baseContainerOpaque, disabledAlpha)
        }

        else -> color.copy(alpha = color.alpha * disabledAlpha)
    }
    val contrastBg = when {
        backdropOpaque == Color.Unspecified -> Color.Unspecified

        dimmedContainer != Color.Transparent && dimmedContainer.alpha >= 1f -> dimmedContainer

        dimmedContainer != Color.Transparent ->
            ColorContrast.blend(backdropOpaque, dimmedContainer, dimmedContainer.alpha)

        else -> backdropOpaque
    }
    val dimmedContent = if (contrastBg != Color.Unspecified) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(contrastBg, contentColor.copy(alpha = 1f), disabledAlpha),
            bg = contrastBg,
            minRatio = disabledContentFloor,
        )
    } else {
        contentColor.copy(alpha = contentColor.alpha * disabledAlpha)
    }
    val dimmedBorder = border?.let { stroke ->
        val solidColor = (stroke.brush as? SolidColor)?.value
        if (solidColor != null) {
            val resolvedBorderColor = if (contrastBg != Color.Unspecified) {
                ColorContrast.ensureMinContrast(
                    fg = ColorContrast.blend(contrastBg, solidColor.copy(alpha = 1f), disabledAlpha),
                    bg = contrastBg,
                    minRatio = disabledBorderFloor,
                )
            } else {
                solidColor.copy(alpha = solidColor.alpha * disabledAlpha)
            }
            LookResolver.borderStroke(color = resolvedBorderColor, width = stroke.width)
        } else {
            stroke
        }
    }
    return ThemedClickableSurfaceColors(
        containerColor = dimmedContainer,
        contentColor = dimmedContent,
        border = dimmedBorder,
    )
}

internal fun resolveThemedSurfaceColorsForBackdrop(
    enabled: Boolean,
    surfaceColor: Color,
    contentColor: Color,
    border: BorderStroke?,
    highContrast: Boolean,
    resolvedTreatmentContainer: Color,
    fallbackSurface: Color,
): ThemedClickableSurfaceColors = resolveThemedClickableSurfaceColors(
    enabled = enabled,
    color = surfaceColor,
    contentColor = contentColor,
    border = border,
    highContrast = highContrast,
    surfaceColor = if (surfaceColor == Color.Transparent && resolvedTreatmentContainer != Color.Transparent) {
        resolvedTreatmentContainer
    } else {
        fallbackSurface
    },
)

@Composable
internal fun Modifier.themedClickableSurfaceInteractiveModifier(
    look: ResolvedLook,
    interactionSource: MutableInteractionSource,
    enabled: Boolean,
    shape: Shape,
    stateTokens: ThemedControlStateTokens,
): Modifier {
    val drawInteractiveBorder = !look.retroControlBevel.enabled &&
        !look.usesRetroBevelChrome() &&
        !look.usesSkeuomorphTactileBevel()
    return this
        .defaultMinSize(
            minWidth = look.densityTokens.minTouchTarget,
            minHeight = look.densityTokens.minTouchTarget,
        )
        .minimumInteractiveComponentSize()
        .themedInteractiveState(
            interactionSource = interactionSource,
            enabled = enabled,
            shape = shape,
            pointerIcon = PointerIcon.Hand,
            stateTokens = stateTokens,
            borderWidth = look.controlBorderWidth,
            drawBorder = drawInteractiveBorder,
        )
        .linkpointFocusRingIndicator(interactionSource, shape = shape)
}

internal fun Modifier.themedSurfaceRuleDecoration(
    ruleStyle: ThemedCardRuleStyle,
): Modifier = if (ruleStyle.topRuleWidth > 0.dp || ruleStyle.bottomRuleWidth > 0.dp) {
    drawWithContent {
        drawContent()
        if (ruleStyle.topRuleWidth > 0.dp) {
            val rulePx = ruleStyle.topRuleWidth.toPx()
            drawRect(
                color = ruleStyle.ruleColor,
                topLeft = Offset.Zero,
                size = Size(size.width, rulePx),
            )
        }
        if (ruleStyle.bottomRuleWidth > 0.dp) {
            val rulePx = ruleStyle.bottomRuleWidth.toPx()
            drawRect(
                color = ruleStyle.ruleColor,
                topLeft = Offset(0f, size.height - rulePx),
                size = Size(size.width, rulePx),
            )
        }
    }
} else {
    this
}

@Composable
internal fun rememberSliderNumericValueChipColors(
    enabled: Boolean,
    colorScheme: ColorScheme,
    border: BorderStroke?,
    containerColor: Color = resolveSliderControlContainerColor(
        look = LocalLinkpointLook.current,
        colorScheme = colorScheme,
    ),
): ThemedClickableSurfaceColors = resolveThemedClickableSurfaceColors(
    enabled = enabled,
    color = containerColor,
    contentColor = colorScheme.onSurface,
    border = border,
    highContrast = LocalHighContrastEnabled.current,
    surfaceColor = colorScheme.surface,
)
