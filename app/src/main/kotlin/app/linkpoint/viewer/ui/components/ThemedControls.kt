package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook

/** Semantic visual emphasis variants for [ThemedButton]. */
enum class ThemedButtonVariant {
    PRIMARY,
    TONAL,
    OUTLINED,
    TEXT,
}

/**
 * Semantic look-driven button wrapper replacing raw Material 3 `Button`, `FilledTonalButton`,
 * `OutlinedButton`, and `TextButton` across screen files.
 *
 * Reads [LocalLinkpointLook] for shape, borders, and WCAG 2.2 AA verified colors, while
 * guaranteeing >= 48dp minimum touch target size and TalkBack `Role.Button` semantics.
 */
@Composable
fun ThemedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ThemedButtonVariant = ThemedButtonVariant.PRIMARY,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val resolvedShape = shape ?: look.buttonShape
    val sizedModifier = modifier.minimumInteractiveComponentSize()

    when (variant) {
        ThemedButtonVariant.PRIMARY -> Button(
            onClick = onClick,
            modifier = sizedModifier,
            enabled = enabled,
            shape = resolvedShape,
            colors = colors ?: ButtonDefaults.buttonColors(
                containerColor = look.primaryButtonContainer,
                contentColor = look.primaryButtonContent,
            ),
            border = border,
            contentPadding = contentPadding,
            interactionSource = interactionSource,
            content = content,
        )

        ThemedButtonVariant.TONAL -> FilledTonalButton(
            onClick = onClick,
            modifier = sizedModifier,
            enabled = enabled,
            shape = resolvedShape,
            colors = colors ?: ButtonDefaults.filledTonalButtonColors(
                containerColor = look.tonalButtonContainer,
                contentColor = look.tonalButtonContent,
            ),
            border = border,
            contentPadding = contentPadding,
            interactionSource = interactionSource,
            content = content,
        )

        ThemedButtonVariant.OUTLINED -> OutlinedButton(
            onClick = onClick,
            modifier = sizedModifier,
            enabled = enabled,
            shape = resolvedShape,
            colors = colors ?: ButtonDefaults.outlinedButtonColors(
                contentColor = look.outlinedButtonContent,
            ),
            border = border ?: BorderStroke(look.controlBorderWidth, look.outlinedButtonBorder),
            contentPadding = contentPadding,
            interactionSource = interactionSource,
            content = content,
        )

        ThemedButtonVariant.TEXT -> TextButton(
            onClick = onClick,
            modifier = sizedModifier,
            enabled = enabled,
            shape = resolvedShape,
            colors = colors ?: ButtonDefaults.textButtonColors(
                contentColor = look.textButtonContent,
            ),
            border = border,
            contentPadding = contentPadding,
            interactionSource = interactionSource,
            content = content,
        )
    }
}

/**
 * Semantic look-driven text field wrapper replacing raw Material 3 `OutlinedTextField` / `TextField`
 * across screen files. Applies [LocalLinkpointLook] input shape, surface container, and WCAG 2.2 AA
 * border and text colors.
 */
@Composable
fun ThemedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape? = null,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        shape = shape ?: look.inputShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = look.inputContainer,
            unfocusedContainerColor = look.inputContainer,
            focusedBorderColor = look.inputFocusedBorder,
            unfocusedBorderColor = look.inputUnfocusedBorder,
            focusedTextColor = look.inputTextColor,
            unfocusedTextColor = look.inputTextColor,
            focusedPlaceholderColor = look.inputPlaceholderColor,
            unfocusedPlaceholderColor = look.inputPlaceholderColor,
            focusedLabelColor = look.inputFocusedBorder,
            unfocusedLabelColor = look.inputPlaceholderColor,
            cursorColor = look.inputFocusedBorder,
            errorBorderColor = cs.error,
            errorLabelColor = cs.error,
        ),
    )
}

/**
 * Semantic look-driven password text field backed by Material 3 [OutlinedSecureTextField].
 */
@Composable
fun ThemedSecureTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    passwordVisible: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    shape: Shape? = null,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val state = rememberTextFieldState(initialText = value)
    val latestValue by rememberUpdatedState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)

    LaunchedEffect(value) {
        if (state.text.toString() != value) {
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { current ->
            if (current != latestValue) {
                latestOnValueChange(current)
            }
        }
    }

    OutlinedSecureTextField(
        state = state,
        modifier = modifier,
        enabled = enabled,
        textStyle = textStyle,
        label = label?.let { l -> { l() } },
        trailingIcon = trailingIcon,
        isError = isError,
        textObfuscationMode = if (passwordVisible) {
            TextObfuscationMode.Visible
        } else {
            TextObfuscationMode.Hidden
        },
        keyboardOptions = keyboardOptions,
        shape = shape ?: look.inputShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = look.inputContainer,
            unfocusedContainerColor = look.inputContainer,
            focusedBorderColor = look.inputFocusedBorder,
            unfocusedBorderColor = look.inputUnfocusedBorder,
            focusedTextColor = look.inputTextColor,
            unfocusedTextColor = look.inputTextColor,
            focusedPlaceholderColor = look.inputPlaceholderColor,
            unfocusedPlaceholderColor = look.inputPlaceholderColor,
            focusedLabelColor = look.inputFocusedBorder,
            unfocusedLabelColor = look.inputPlaceholderColor,
            cursorColor = look.inputFocusedBorder,
            errorBorderColor = cs.error,
            errorLabelColor = cs.error,
        ),
    )
}

/**
 * Semantic look-driven chip wrapper replacing raw Material 3 `FilterChip` and `AssistChip` across
 * screen files. Applies [LocalLinkpointLook] chip shape, border, and WCAG-verified active/inactive
 * colors while preserving >= 48dp minimum touch target size.
 */
@Composable
fun ThemedChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
) {
    val look = LocalLinkpointLook.current
    val resolvedShape = shape ?: look.chipShape
    val sizedModifier = modifier.minimumInteractiveComponentSize()

    if (selected != null) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = label,
            modifier = sizedModifier,
            enabled = enabled,
            leadingIcon = leadingIcon,
            shape = resolvedShape,
            colors = FilterChipDefaults.filterChipColors(
                containerColor = look.chipInactiveContainer,
                labelColor = look.chipInactiveContent,
                iconColor = look.chipInactiveContent,
                selectedContainerColor = look.chipActiveContainer,
                selectedLabelColor = look.chipActiveContent,
                selectedLeadingIconColor = look.chipActiveContent,
            ),
            border = FilterChipDefaults.filterChipBorder(
                enabled = enabled,
                selected = selected,
                borderColor = look.chipBorderColor,
                selectedBorderColor = look.chipActiveContainer,
                borderWidth = look.controlBorderWidth,
                selectedBorderWidth = look.controlBorderWidth,
            ),
        )
    } else {
        AssistChip(
            onClick = onClick,
            label = label,
            modifier = sizedModifier,
            enabled = enabled,
            leadingIcon = leadingIcon,
            shape = resolvedShape,
            colors = AssistChipDefaults.assistChipColors(
                containerColor = look.chipInactiveContainer,
                labelColor = look.chipInactiveContent,
                leadingIconContentColor = look.chipInactiveContent,
            ),
            border = AssistChipDefaults.assistChipBorder(
                enabled = enabled,
                borderColor = look.chipBorderColor,
                borderWidth = look.controlBorderWidth,
            ),
        )
    }
}

/**
 * Standalone skin-native interactive switch wrapping [SkinSwitchIndicator] with >= 48dp touch
 * target, haptics, and `Role.Switch` semantics for inline toggle slots where a full
 * [ThemedSwitchRow] is not applicable.
 */
@Composable
fun ThemedSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (onCheckedChange == null) {
        SkinSwitchIndicator(checked = checked, enabled = enabled, modifier = modifier)
        return
    }
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { next ->
                    LinkpointHaptics.performToggle(view, next, hapticsEnabled)
                    onCheckedChange(next)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        SkinSwitchIndicator(checked = checked, enabled = enabled)
    }
}
