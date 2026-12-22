package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator

internal data class HairlineChipTabTokens(
    val containerColor: Color,
    val contentColor: Color,
    val underlineColor: Color?,
    val shape: Shape,
)

internal fun resolveHairlineChipTabTokens(
    selected: Boolean?,
    enabled: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme),
): HairlineChipTabTokens {
    val contentColor = when {
        !enabled -> stateTokens.buttonTextDisabledContentColor
        selected == true -> look.segActiveContent
        selected == false -> look.segInactiveContent
        else -> look.chipInactiveContent
    }
    val underlineColor = when {
        selected == true && enabled -> look.chipActiveContainer
        selected == true && !enabled -> stateTokens.buttonOutlinedDisabledBorderColor
        else -> null
    }
    return HairlineChipTabTokens(
        containerColor = Color.Transparent,
        contentColor = contentColor,
        underlineColor = underlineColor,
        shape = RectangleShape,
    )
}

@Composable
internal fun ThemedHairlineChipTab(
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
) {
    val indication = LocalIndication.current
    val interactionModifier = if (selected != null) {
        Modifier.audioSelectable(
            selected = selected,
            interactionSource = interactionSource,
            indication = indication,
            enabled = enabled,
            role = Role.Tab,
            sound = if (playInteractionSound) UiInteractionSound.SELECTION_TICK else null,
            suppressWhenSelected = false,
            onClick = onClick,
        )
    } else {
        Modifier.audioClickable(
            interactionSource = interactionSource,
            indication = indication,
            enabled = enabled,
            role = Role.Button,
            sound = if (playInteractionSound) UiInteractionSound.BUTTON_TAP else null,
            onClick = onClick,
        )
    }
    val underlineModifier = tokens.underlineColor?.let { ruleColor ->
        Modifier.drawBehind {
            val barPx = 2.dp.toPx()
            drawRect(
                color = ruleColor,
                topLeft = Offset(0f, size.height - barPx),
                size = Size(size.width, barPx),
            )
        }
    } ?: Modifier
    val baseStyle = MaterialTheme.typography.labelLarge
    val labelStyle = baseStyle.copy(
        fontWeight = if (selected == true) FontWeight.Bold else FontWeight.Medium,
    )

    CompositionLocalProvider(LocalFocusRingShape provides tokens.shape) {
        Box(
            modifier = modifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(minHeight = minTouchTarget)
                .linkpointFocusRingIndicator(interactionSource, shape = tokens.shape)
                .clip(tokens.shape)
                .background(tokens.containerColor)
                .then(underlineModifier)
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    leadingIcon?.invoke()
                    label()
                }
            }
        }
    }
}
