package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.resolveSegmentedTextActiveUnderlineWidth

fun resolveMacAquaSegmentedTabGel(
    containerColor: Color,
    contentColor: Color,
    primary: Color,
    scrim: Color,
    onSurface: Color,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
    enabled: Boolean = true,
    surface: Color = Color.Unspecified,
): MacAquaGelStyle {
    val resolved = resolveMacAquaGelStyle(
        containerColor = containerColor.copy(alpha = 1f),
        primary = primary,
        scrim = scrim,
        specularHighlight = specularHighlight,
        foreground = contentColor,
        alternateForeground = onSurface,
        minContrastRatio = policy.textFloor,
        cornerRadius = 999.dp,
        allowSpecular = policy.allowGelSpecular,
    )
    if (enabled) return resolved
    val disabledAlpha = if (policy.highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
    } else {
        ThemedControlStateTokens.DISABLED_ALPHA
    }
    val disabledFloor = policy.chromeFloor
    val blendTarget = if (surface != Color.Unspecified) {
        surface.copy(alpha = 1f)
    } else if (ColorContrast.relativeLuminance(resolved.base) > 0.5) {
        ColorContrast.NEUTRAL_LIGHT
    } else {
        ColorContrast.NEUTRAL_DARK
    }
    val disabledBase = ColorContrast.blend(
        blendTarget,
        resolved.base.copy(alpha = 1f),
        disabledAlpha,
    )
    return resolveMacAquaGelStyle(
        containerColor = disabledBase,
        primary = primary,
        scrim = scrim,
        specularHighlight = specularHighlight.copy(alpha = specularHighlight.alpha * 0.55f),
        foreground = ColorContrast.blend(
            resolved.contentColor ?: onSurface,
            disabledBase,
            0.32f,
        ),
        alternateForeground = onSurface,
        minContrastRatio = disabledFloor,
        cornerRadius = 999.dp,
        allowSpecular = policy.allowGelSpecular,
    )
}

data class HairlineChipTabTokens(
    val containerColor: Color,
    val contentColor: Color,
    val underlineColor: Color?,
    val shape: Shape,
    val underlineWidth: Dp = 2.dp,
)

fun resolveHairlineChipTabTokens(
    selected: Boolean?,
    enabled: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highContrast: Boolean = false,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = highContrast,
    ),
    accent: Color? = null,
): HairlineChipTabTokens {
    val effectiveHighContrast = highContrast || look.highContrast
    val effectiveLook = if (effectiveHighContrast == look.highContrast) {
        look
    } else {
        look.copy(highContrast = true)
    }
    val contentColor = when {
        !enabled -> stateTokens.buttonTextDisabledContentColor
        selected == true -> look.segActiveContent
        selected == false -> look.segInactiveContent
        else -> look.chipInactiveContent
    }
    val underlineColor = when {
        selected == true && enabled -> accent ?: look.chipActiveContainer
        selected == true && !enabled -> stateTokens.buttonOutlinedDisabledBorderColor
        else -> null
    }
    return HairlineChipTabTokens(
        containerColor = Color.Transparent,
        contentColor = contentColor,
        underlineColor = underlineColor,
        shape = RectangleShape,
        underlineWidth = resolveSegmentedTextActiveUnderlineWidth(effectiveLook),
    )
}

/**
 * Draws the bottom hairline indicator for a hairline chip/tab using [tokens]'s
 * [HairlineChipTabTokens.underlineColor] and [HairlineChipTabTokens.underlineWidth].
 */
fun Modifier.hairlineChipTabUnderline(tokens: HairlineChipTabTokens): Modifier {
    val ruleColor = tokens.underlineColor ?: return this
    if (tokens.underlineWidth <= 0.dp) return this
    return drawBehind {
        val barPx = tokens.underlineWidth.toPx()
        if (barPx > 0f) {
            drawRect(
                color = ruleColor,
                topLeft = Offset(0f, size.height - barPx),
                size = Size(size.width, barPx),
            )
        }
    }
}

@Composable
fun ThemedHairlineChipTab(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier,
    selected: Boolean?,
    enabled: Boolean,
    playInteractionSound: Boolean,
    leadingIcon: (@Composable () -> Unit)?,
    interactionSource: MutableInteractionSource,
    tokens: HairlineChipTabTokens,
    minTouchTarget: Dp,
    horizontalPadding: Dp,
    verticalPadding: Dp,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    sound: UiInteractionSound? = if (selected != null) UiInteractionSound.SELECTION_TICK else UiInteractionSound.BUTTON_TAP,
    suppressSoundWhenSelected: Boolean = false,
    semanticsModifier: Modifier = Modifier,
    checked: Boolean? = null,
    role: Role? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val look = LocalLinkpointLook.current
    val indication = LocalIndication.current
    val drawInteractiveBorder = shouldDrawInteractiveBorderForTabStyle(
        segStyle = look.look.seg,
        isRetroBevel = look.usesRetroBevelChrome(),
        isSkeuomorphBevel = look.usesSkeuomorphTactileBevel(),
    )
    val isActive = checked ?: (selected == true)
    val interactionModifier = when {
        onLongClick != null -> {
            val resolvedRole = when {
                checked != null -> if (role == null || role == Role.Button) Role.Checkbox else role
                selected != null || role == Role.Tab || role == Role.RadioButton -> role ?: Role.Tab
                else -> role ?: Role.Button
            }
            val resolvedSound = if (playInteractionSound) {
                when {
                    checked != null -> if (!checked) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF
                    else -> sound
                }
            } else {
                null
            }
            Modifier
                .audioCombinedClickable(
                    onClickLabel = onClickLabel?.takeIf { it.isNotBlank() } ?: "Select",
                    enabled = enabled,
                    role = resolvedRole,
                    onLongClickLabel = onLongClickLabel,
                    onLongClick = onLongClick,
                    sound = resolvedSound,
                    hapticEffect = if (checked != null || selected != null) HapticEffect.SELECTION_TICK else HapticEffect.CHIP_TAP,
                    interactionSource = interactionSource,
                    indication = indication,
                    onClick = onClick,
                )
                .semantics {
                    if (checked != null) {
                        this.toggleableState = ToggleableState(checked)
                    } else if (selected != null) {
                        this.selected = selected
                    }
                }
        }

        checked != null -> {
            val resolvedToggleRole = if (role == null || role == Role.Button) Role.Checkbox else role
            Modifier.audioToggleable(
                value = checked,
                interactionSource = interactionSource,
                indication = indication,
                enabled = enabled,
                role = resolvedToggleRole,
                onClickLabel = onClickLabel,
                sound = if (playInteractionSound) {
                    { nextValue ->
                        if (nextValue) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF
                    }
                } else {
                    { null }
                },
                hapticEffect = { HapticEffect.SELECTION_TICK },
                onValueChange = { onClick() },
            )
        }

        selected != null || role == Role.Tab || role == Role.RadioButton -> {
            Modifier.audioSelectable(
                selected = selected == true,
                interactionSource = interactionSource,
                indication = indication,
                enabled = enabled,
                role = role ?: Role.Tab,
                onClickLabel = onClickLabel,
                sound = if (playInteractionSound) sound else null,
                suppressWhenSelected = suppressSoundWhenSelected,
                hapticEffect = HapticEffect.SELECTION_TICK,
                onClick = onClick,
            )
        }

        else -> {
            Modifier.audioClickable(
                interactionSource = interactionSource,
                indication = indication,
                enabled = enabled,
                onClickLabel = onClickLabel,
                role = role ?: Role.Button,
                sound = if (playInteractionSound) sound else null,
                hapticEffect = HapticEffect.CHIP_TAP,
                onClick = onClick,
            )
        }
    }
    val baseStyle = MaterialTheme.typography.labelLarge
    val labelStyle = baseStyle.copy(
        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
        letterSpacing = look.chipLabelLetterSpacing,
    )

    CompositionLocalProvider(LocalFocusRingShape provides tokens.shape) {
        Box(
            modifier = modifier
                .then(semanticsModifier)
                .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
                .minimumInteractiveComponentSize()
                .defaultMinSize(minHeight = minTouchTarget)
                .linkpointFocusRingIndicator(interactionSource, shape = tokens.shape)
                .clip(tokens.shape)
                .background(tokens.containerColor)
                .hairlineChipTabUnderline(tokens)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = enabled,
                    shape = tokens.shape,
                    drawBorder = drawInteractiveBorder,
                )
                .then(interactionModifier)
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(
                LocalContentColor provides tokens.contentColor,
                LocalTextStyle provides labelStyle,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    leadingIcon?.invoke()
                    label()
                    trailingContent?.invoke(this)
                }
            }
        }
    }
}
