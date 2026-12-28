package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.SurfaceTreatment

/**
 * Remembers [ThemedControlStateTokens] derived from the active [LocalLinkpointLook],
 * [MaterialTheme.colorScheme], [LocalLinkpoint], [LocalHighContrastEnabled],
 * [LocalGlassEffectsEnabled], and [LocalFrostedBackdropHost].
 */
@Composable
fun rememberThemedControlStateTokens(): ThemedControlStateTokens {
    val look = LocalLinkpointLook.current
    val colorScheme = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val frostedBackdrop = glassEnabled &&
        (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED)
    return remember(
        look,
        colorScheme,
        lp.trackFill,
        highContrast,
        frostedBackdrop,
        lp.isLight,
        lp.specularHighlight,
        glassEnabled,
    ) {
        ThemedControlStateTokens.resolve(
            look = look,
            colorScheme = colorScheme,
            trackFill = lp.trackFill,
            highContrast = highContrast,
            frostedBackdrop = frostedBackdrop,
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
            glassEnabled = glassEnabled,
        )
    }
}

/**
 * Shared Compose modifier that observes hover, press, and drag interactions on an existing
 * [interactionSource], applies Linkpoint's contrast-verified state overlay and border accent,
 * and attaches a pointer hover icon when [enabled] is true.
 */
@Composable
fun Modifier.themedInteractiveState(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    shape: Shape = LocalLinkpointLook.current.buttonShape,
    pointerIcon: PointerIcon? = PointerIcon.Hand,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),
    borderWidth: Dp = LocalLinkpointLook.current.controlBorderWidth,
    drawBorder: Boolean = LocalLinkpointLook.current.let { look ->
        !look.retroControlBevel.enabled &&
            !look.usesRetroBevelChrome() &&
            !look.usesSkeuomorphTactileBevel()
    },
    enableHover: Boolean = true,
): Modifier {
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    return this
        .then(
            if (enabled && enableHover) {
                Modifier.hoverable(interactionSource = interactionSource, enabled = true)
            } else {
                Modifier
            },
        )
        .then(
            if (enabled && pointerIcon != null) {
                Modifier.themedPointerHoverIcon(enabled = true, icon = pointerIcon)
            } else {
                Modifier
            },
        )
        .themedInteractiveStateOverlay(
            tokens = stateTokens,
            shape = shape,
            enabled = enabled,
            hovered = isHovered,
            pressed = isPressed,
            dragged = isDragged,
            borderWidth = borderWidth,
            drawBorder = drawBorder,
        )
}

/**
 * Returns whether a tab or segmented selector item should stroke a 4-sided interactive hover/press
 * border. Borderless editorial/text/pivot styles ([SegStyle.TEXT], [SegStyle.PIVOT]) and beveled
 * chrome themes rely on fill-only state overlays so pointer interaction never paints a box border
 * around hairline or beveled tabs.
 */

@Composable
internal fun rememberRetroBevelPolarity(
    look: ResolvedLook,
    interactionSource: MutableInteractionSource,
    selectedOrChecked: Boolean = false,
): RetroBevelPolarity {
    val isPressed = if (look.usesRetroBevelChrome()) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    return resolveRetroBevelPolarity(
        selectedOrChecked = selectedOrChecked,
        pressed = isPressed,
    )
}

@Composable
internal fun rememberBevelRaised(
    look: ResolvedLook,
    interactionSource: MutableInteractionSource,
    selectedOrActive: Boolean = false,
    enabled: Boolean = true,
): Boolean {
    val isPressed = if (enabled && (look.usesSkeuomorphTactileBevel() || look.usesRetroBevelChrome())) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    return !selectedOrActive && !isPressed
}

@Composable
internal fun rememberSkeuomorphBevelRaised(
    look: ResolvedLook,
    interactionSource: MutableInteractionSource,
    selectedOrActive: Boolean = false,
    enabled: Boolean = true,
): Boolean = !selectedOrActive &&
    !(if (look.usesSkeuomorphTactileBevel() && enabled) interactionSource.collectIsPressedAsState().value else false)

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
