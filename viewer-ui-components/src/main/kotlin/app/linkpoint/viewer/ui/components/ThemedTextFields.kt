package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.FocusRingStyle
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.computeInsetFocusOutline
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

/**
 * Semantic look-driven text field wrapper replacing raw Material 3 `OutlinedTextField` / `TextField`
 * across screen files. Applies [LocalLinkpointLook] input shape, surface container, and WCAG 2.2 AA
 * border and text colors.
 *
 * When [errorMessage] is non-blank, sets `isError`, attaches TalkBack `SemanticsProperties.Error`
 * via [Modifier.linkpointFieldError], and renders a polite live-region `supportingText` if the
 * caller did not provide custom [supportingText].
 *
 * When [accessibilityLabel] is non-blank, attaches `SemanticsProperties.ContentDescription` via
 * [Modifier.linkpointFieldLabel] so TalkBack announces a persistent accessible name even when
 * [label] is omitted (for example, compact single-row inputs paired with an adjacent button or an
 * external header label). On `OutlinedTextField`, setting `contentDescription` can override merged
 * [label] text in some TalkBack versions; prefer [label] for standard form inputs and supply
 * [accessibilityLabel] only when [label] is `null` or when intentionally overriding the spoken
 * name.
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
    errorMessage: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape? = null,
    accessibilityLabel: String? = null,
) {
    val resolvedKeyboardOptions = resolveSingleLineKeyboardOptions(
        keyboardOptions = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
        ),
        singleLine = singleLine,
        enabled = enabled,
        readOnly = readOnly,
    )
    val resolvedKeyboardActions = resolveSingleLineKeyboardActions(
        keyboardActions = keyboardActions,
        resolvedKeyboardOptions = resolvedKeyboardOptions,
        singleLine = singleLine,
        enabled = enabled,
        readOnly = readOnly,
    )
    ThemedTextFieldShell(
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        supportingText = supportingText,
        isError = isError,
        errorMessage = errorMessage,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        shape = shape,
        accessibilityLabel = accessibilityLabel,
        retroContent = { retroModifier, mergedTextStyle, cursorColor, interactionSource, colors, decoration ->
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = retroModifier,
                enabled = enabled,
                readOnly = readOnly,
                textStyle = mergedTextStyle,
                keyboardOptions = resolvedKeyboardOptions,
                keyboardActions = resolvedKeyboardActions,
                singleLine = singleLine,
                maxLines = maxLines,
                minLines = minLines,
                visualTransformation = visualTransformation,
                interactionSource = interactionSource,
                cursorBrush = SolidColor(cursorColor),
                decorationBox = { innerTextField ->
                    decoration(
                        value,
                        innerTextField,
                        singleLine,
                        visualTransformation,
                        placeholder,
                        leadingIcon,
                        trailingIcon,
                        colors,
                    )
                },
            )
        },
    ) { resolvedModifier, resolvedSupportingText, effectiveIsError, interactionSource, resolvedShape, colors ->
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = resolvedModifier,
            enabled = enabled,
            readOnly = readOnly,
            textStyle = textStyle,
            label = label,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            supportingText = resolvedSupportingText,
            isError = effectiveIsError,
            visualTransformation = visualTransformation,
            keyboardOptions = resolvedKeyboardOptions,
            keyboardActions = resolvedKeyboardActions,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            interactionSource = interactionSource,
            shape = resolvedShape,
            colors = colors,
        )
    }
}

/**
 * Semantic look-driven text field wrapper (`TextFieldValue` overload) replacing raw Material 3
 * `OutlinedTextField` / `TextField` across screen files. Applies [LocalLinkpointLook] input shape,
 * surface container, and WCAG 2.2 AA border and text colors.
 *
 * When [errorMessage] is non-blank, sets `isError`, attaches TalkBack `SemanticsProperties.Error`
 * via [Modifier.linkpointFieldError], and renders a polite live-region `supportingText` if the
 * caller did not provide custom [supportingText].
 *
 * When [accessibilityLabel] is non-blank, attaches `SemanticsProperties.ContentDescription` via
 * [Modifier.linkpointFieldLabel] so TalkBack announces a persistent accessible name even when
 * [label] is omitted (for example, compact single-row inputs paired with an adjacent button or an
 * external header label). On `OutlinedTextField`, setting `contentDescription` can override merged
 * [label] text in some TalkBack versions; prefer [label] for standard form inputs and supply
 * [accessibilityLabel] only when [label] is `null` or when intentionally overriding the spoken
 * name.
 */
@Composable
fun ThemedTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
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
    errorMessage: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape? = null,
    accessibilityLabel: String? = null,
) {
    val resolvedKeyboardOptions = resolveSingleLineKeyboardOptions(
        keyboardOptions = resolveThemedTextFieldKeyboardOptions(
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
        ),
        singleLine = singleLine,
        enabled = enabled,
        readOnly = readOnly,
    )
    val resolvedKeyboardActions = resolveSingleLineKeyboardActions(
        keyboardActions = keyboardActions,
        resolvedKeyboardOptions = resolvedKeyboardOptions,
        singleLine = singleLine,
        enabled = enabled,
        readOnly = readOnly,
    )
    ThemedTextFieldShell(
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        supportingText = supportingText,
        isError = isError,
        errorMessage = errorMessage,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        shape = shape,
        accessibilityLabel = accessibilityLabel,
        retroContent = { retroModifier, mergedTextStyle, cursorColor, interactionSource, colors, decoration ->
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = retroModifier,
                enabled = enabled,
                readOnly = readOnly,
                textStyle = mergedTextStyle,
                keyboardOptions = resolvedKeyboardOptions,
                keyboardActions = resolvedKeyboardActions,
                singleLine = singleLine,
                maxLines = maxLines,
                minLines = minLines,
                visualTransformation = visualTransformation,
                interactionSource = interactionSource,
                cursorBrush = SolidColor(cursorColor),
                decorationBox = { innerTextField ->
                    decoration(
                        value.text,
                        innerTextField,
                        singleLine,
                        visualTransformation,
                        placeholder,
                        leadingIcon,
                        trailingIcon,
                        colors,
                    )
                },
            )
        },
    ) { resolvedModifier, resolvedSupportingText, effectiveIsError, interactionSource, resolvedShape, colors ->
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = resolvedModifier,
            enabled = enabled,
            readOnly = readOnly,
            textStyle = textStyle,
            label = label,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            supportingText = resolvedSupportingText,
            isError = effectiveIsError,
            visualTransformation = visualTransformation,
            keyboardOptions = resolvedKeyboardOptions,
            keyboardActions = resolvedKeyboardActions,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            interactionSource = interactionSource,
            shape = resolvedShape,
            colors = colors,
        )
    }
}

/**
 * Semantic search, filter, and find preset wrapping [ThemedTextField] with `singleLine = true`
 * and [ImeAction.Search] configured by default.
 *
 * When [onSearch] is `null`, pressing the IME Search key or hardware Enter dismisses the soft
 * keyboard and clears input focus without modifying the query. Callers with custom search or
 * match-stepping behavior can supply [onSearch], and callers customizing capitalization or
 * keyboard type can pass [keyboardOptions] (an [ImeAction.Unspecified] action is automatically
 * resolved to [ImeAction.Search]).
 */
@Composable
fun ThemedSearchTextField(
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
    errorMessage: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    onSearch: (() -> Unit)? = null,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape? = null,
    accessibilityLabel: String? = null,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val effectiveKeyboardOptions = if (keyboardOptions.imeAction == ImeAction.Unspecified) {
        keyboardOptions.copy(imeAction = ImeAction.Search)
    } else {
        keyboardOptions
    }
    val resolvedOnSearch: () -> Unit = onSearch ?: {
        keyboardController?.hide()
        focusManager.clearFocus()
    }
    ThemedTextField(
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
        errorMessage = errorMessage,
        visualTransformation = visualTransformation,
        keyboardOptions = effectiveKeyboardOptions,
        keyboardActions = KeyboardActions(onSearch = { resolvedOnSearch() }),
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        shape = shape,
        accessibilityLabel = accessibilityLabel,
    )
}

const val RETRO_TEXT_FIELD_WELL_TAG = "retro_text_field_well"
const val FROSTED_TEXT_FIELD_WELL_TAG = "frosted_text_field_well"
const val MAC_AQUA_TEXT_FIELD_WELL_TAG = "mac_aqua_text_field_well"

const val THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG = "themed_text_field_custom_outline"
private val OUTLINED_TEXT_FIELD_LABEL_TOP_PADDING = 8.dp

private typealias RetroTextFieldDecorationRenderer = @Composable (
    value: String,
    innerTextField: @Composable () -> Unit,
    singleLine: Boolean,
    visualTransformation: VisualTransformation,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    colors: TextFieldColors,
) -> Unit

@Composable
private fun ThemedTextFieldShell(
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    textStyle: TextStyle,
    label: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    isError: Boolean,
    errorMessage: String?,
    singleLine: Boolean,
    minLines: Int,
    maxLines: Int,
    shape: Shape?,
    accessibilityLabel: String?,
    retroContent: @Composable (
        retroModifier: Modifier,
        mergedTextStyle: TextStyle,
        cursorColor: Color,
        interactionSource: MutableInteractionSource,
        colors: TextFieldColors,
        decoration: RetroTextFieldDecorationRenderer,
    ) -> Unit,
    standardContent: @Composable (
        resolvedModifier: Modifier,
        resolvedSupportingText: (@Composable () -> Unit)?,
        effectiveIsError: Boolean,
        interactionSource: MutableInteractionSource,
        resolvedShape: Shape,
        colors: TextFieldColors,
    ) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val frostedMode = rememberFrostedControlSurfaceMode(look = look, glassEnabled = glassEnabled)
    val useFrostedGlass = frostedMode == FrostedControlSurfaceMode.STANDALONE_GLASS
    val useNestedFrostedInset = frostedMode == FrostedControlSurfaceMode.NESTED_INSET
    val useFrostedDecoration = useFrostedGlass || useNestedFrostedInset
    val retroBevel = look.retroControlBevel
    val useRetroBevel = retroBevel.enabled
    val useMacAquaDecoration = !useRetroBevel &&
        !useFrostedDecoration &&
        look.usesMacAquaControls
    val useCustomOutlineThickness = !useRetroBevel &&
        !useFrostedDecoration &&
        !useMacAquaDecoration &&
        (look.controlBorderWidth > OutlinedTextFieldDefaults.UnfocusedBorderThickness || highContrast)
    val useDecoratedPath = useRetroBevel || useFrostedDecoration || useMacAquaDecoration || useCustomOutlineThickness
    val resolvedShape = resolveThemedTextFieldShape(
        look = look,
        explicitShape = shape,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
    )
    val effectiveIsError = isError || !errorMessage.isNullOrBlank()
    val stateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = cs,
        highContrast = highContrast,
    )
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused = interactionSource.collectIsFocusedAsState().value
    val isHovered = interactionSource.collectIsHoveredAsState().value
    val effectiveHovered = enabled && isHovered && !isFocused && !effectiveIsError
    val baseModifier = modifier
        .hoverable(interactionSource = interactionSource, enabled = enabled)
        .themedPointerHoverIcon(enabled = enabled && !readOnly, icon = PointerIcon.Text)
        .then(
            if (!enabled || readOnly) {
                Modifier.pointerHoverIcon(icon = PointerIcon.Default, overrideDescendants = true)
            } else {
                Modifier
            },
        )
        .then(if (!readOnly) Modifier.autoWorldTextInputFocus() else Modifier)
        .linkpointFieldLabel(accessibilityLabel)
        .linkpointFieldError(errorMessage)
    val resolvedSupportingText = resolveThemedTextFieldSupportingText(
        supportingText = supportingText,
        errorMessage = errorMessage,
    )
    val macAquaColors = if (useMacAquaDecoration) {
        resolveMacAquaTextFieldColors(
            look = look,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val colors = if (macAquaColors != null) {
        OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            errorContainerColor = Color.Transparent,
            focusedBorderColor = Color.Transparent,
            unfocusedBorderColor = Color.Transparent,
            disabledBorderColor = Color.Transparent,
            errorBorderColor = Color.Transparent,
            focusedTextColor = macAquaColors.textColor,
            unfocusedTextColor = macAquaColors.textColor,
            disabledTextColor = macAquaColors.disabledTextColor,
            errorTextColor = macAquaColors.errorTextColor,
            focusedPlaceholderColor = macAquaColors.placeholderColor,
            unfocusedPlaceholderColor = macAquaColors.placeholderColor,
            disabledPlaceholderColor = macAquaColors.disabledPlaceholderColor,
            errorPlaceholderColor = macAquaColors.errorPlaceholderColor,
            focusedLabelColor = macAquaColors.focusedLabelColor,
            unfocusedLabelColor = macAquaColors.unfocusedLabelColor,
            disabledLabelColor = macAquaColors.disabledLabelColor,
            errorLabelColor = macAquaColors.errorLabelColor,
            focusedLeadingIconColor = macAquaColors.leadingIconColor,
            unfocusedLeadingIconColor = macAquaColors.leadingIconColor,
            disabledLeadingIconColor = macAquaColors.disabledIconColor,
            errorLeadingIconColor = macAquaColors.errorIconColor,
            focusedTrailingIconColor = macAquaColors.trailingIconColor,
            unfocusedTrailingIconColor = macAquaColors.trailingIconColor,
            disabledTrailingIconColor = macAquaColors.disabledIconColor,
            errorTrailingIconColor = macAquaColors.errorIconColor,
            focusedSupportingTextColor = macAquaColors.supportingTextColor,
            unfocusedSupportingTextColor = macAquaColors.supportingTextColor,
            disabledSupportingTextColor = macAquaColors.disabledSupportingTextColor,
            errorSupportingTextColor = macAquaColors.errorSupportingTextColor,
            cursorColor = macAquaColors.cursorColor,
            errorCursorColor = macAquaColors.errorCursorColor,
        )
    } else {
        resolveThemedTextFieldColors(
            look = look,
            colorScheme = cs,
            useFrostedGlass = useFrostedDecoration,
            forceOpaqueContainer = frostedMode == FrostedControlSurfaceMode.OPAQUE_FALLBACK,
            useNestedFrostedInset = useNestedFrostedInset,
            isHovered = !useDecoratedPath && effectiveHovered,
        )
    }
    if (useDecoratedPath) {
        val resolvedTextColor = textStyle.color.takeOrElse {
            when {
                !enabled -> colors.disabledTextColor
                effectiveIsError -> colors.errorTextColor
                isFocused -> colors.focusedTextColor
                else -> colors.unfocusedTextColor
            }
        }
        val mergedTextStyle = textStyle.merge(TextStyle(color = resolvedTextColor))
        val cursorColor = if (effectiveIsError) colors.errorCursorColor else colors.cursorColor
        val outlineThickness = if (useCustomOutlineThickness) {
            resolveThemedTextFieldOutlineBorderThickness(look = look, highContrast = highContrast)
        } else {
            null
        }
        val decoratedModifier = baseModifier
            .then(
                if (useCustomOutlineThickness) {
                    Modifier.themedTextFieldChromeModifier(
                        look = look,
                        colorScheme = cs,
                        resolvedShape = resolvedShape,
                        enabled = enabled,
                    )
                } else {
                    Modifier
                },
            )
            .semantics(mergeDescendants = true) {}
            .then(
                if (useCustomOutlineThickness && label != null) {
                    Modifier.padding(top = OUTLINED_TEXT_FIELD_LABEL_TOP_PADDING)
                } else {
                    Modifier
                },
            )
            .defaultMinSize(
                minWidth = OutlinedTextFieldDefaults.MinWidth,
                minHeight = OutlinedTextFieldDefaults.MinHeight,
            )
        CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
            retroContent(
                decoratedModifier,
                mergedTextStyle,
                cursorColor,
                interactionSource,
                colors,
            ) { valueText, innerTextField, singleLine, visualTransformation, placeholder, leadingIcon, trailingIcon, fieldColors ->
                when {
                    useRetroBevel -> {
                        RetroBevelTextFieldDecoration(
                            value = valueText,
                            innerTextField = innerTextField,
                            enabled = enabled,
                            singleLine = singleLine,
                            visualTransformation = visualTransformation,
                            interactionSource = interactionSource,
                            isError = effectiveIsError,
                            isFocused = isFocused,
                            isHovered = effectiveHovered,
                            label = label,
                            placeholder = placeholder,
                            leadingIcon = leadingIcon,
                            trailingIcon = trailingIcon,
                            supportingText = resolvedSupportingText,
                            shape = resolvedShape,
                            colors = fieldColors,
                            look = look,
                            stateTokens = stateTokens,
                            highContrast = highContrast,
                            retroBevel = retroBevel,
                            focusRingStyle = look.focusRingStyle,
                        )
                    }

                    useMacAquaDecoration && macAquaColors != null -> {
                        MacAquaTextFieldDecoration(
                            value = valueText,
                            innerTextField = innerTextField,
                            enabled = enabled,
                            singleLine = singleLine,
                            visualTransformation = visualTransformation,
                            interactionSource = interactionSource,
                            isError = effectiveIsError,
                            isFocused = isFocused,
                            isHovered = effectiveHovered,
                            label = label,
                            placeholder = placeholder,
                            leadingIcon = leadingIcon,
                            trailingIcon = trailingIcon,
                            supportingText = resolvedSupportingText,
                            shape = resolvedShape,
                            colors = fieldColors,
                            look = look,
                            stateTokens = stateTokens,
                            aquaColors = macAquaColors,
                            glassEnabled = glassEnabled,
                            highContrast = highContrast,
                        )
                    }

                    useCustomOutlineThickness && outlineThickness != null -> {
                        ThickOutlineTextFieldDecoration(
                            value = valueText,
                            innerTextField = innerTextField,
                            enabled = enabled,
                            singleLine = singleLine,
                            visualTransformation = visualTransformation,
                            interactionSource = interactionSource,
                            isError = effectiveIsError,
                            isHovered = effectiveHovered,
                            label = label,
                            placeholder = placeholder,
                            leadingIcon = leadingIcon,
                            trailingIcon = trailingIcon,
                            supportingText = resolvedSupportingText,
                            shape = resolvedShape,
                            colors = fieldColors,
                            look = look,
                            stateTokens = stateTokens,
                            outlineThickness = outlineThickness,
                        )
                    }

                    else -> {
                        FrostedTextFieldDecoration(
                            value = valueText,
                            innerTextField = innerTextField,
                            enabled = enabled,
                            singleLine = singleLine,
                            visualTransformation = visualTransformation,
                            interactionSource = interactionSource,
                            isError = effectiveIsError,
                            isFocused = isFocused,
                            isHovered = effectiveHovered,
                            label = label,
                            placeholder = placeholder,
                            leadingIcon = leadingIcon,
                            trailingIcon = trailingIcon,
                            supportingText = resolvedSupportingText,
                            shape = resolvedShape,
                            colors = fieldColors,
                            look = look,
                            stateTokens = stateTokens,
                            highContrast = highContrast,
                            useShaderBackdrop = useFrostedGlass,
                        )
                    }
                }
            }
        }
    } else {
        val resolvedModifier = baseModifier
            .themedTextFieldChromeModifier(
                look = look,
                colorScheme = cs,
                resolvedShape = resolvedShape,
                enabled = enabled,
            )
        standardContent(
            resolvedModifier,
            resolvedSupportingText,
            effectiveIsError,
            interactionSource,
            resolvedShape,
            colors,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThickOutlineTextFieldDecoration(
    value: String,
    innerTextField: @Composable () -> Unit,
    enabled: Boolean,
    singleLine: Boolean,
    visualTransformation: VisualTransformation,
    interactionSource: MutableInteractionSource,
    isError: Boolean,
    isHovered: Boolean,
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    shape: Shape,
    colors: TextFieldColors,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    outlineThickness: ThemedTextFieldOutlineBorderThickness,
) {
    OutlinedTextFieldDefaults.DecorationBox(
        value = value,
        visualTransformation = visualTransformation,
        innerTextField = innerTextField,
        placeholder = placeholder,
        label = label,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        singleLine = singleLine,
        enabled = enabled,
        isError = isError,
        interactionSource = interactionSource,
        colors = colors,
        container = {
            OutlinedTextFieldDefaults.Container(
                enabled = enabled,
                isError = isError,
                interactionSource = interactionSource,
                modifier = Modifier
                    .testTag(THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG)
                    .themedInteractiveStateOverlay(
                        tokens = stateTokens,
                        shape = shape,
                        enabled = enabled,
                        hovered = isHovered,
                        borderWidth = outlineThickness.unfocused,
                        drawBorder = look.shouldDrawInteractiveBorder() && !isError,
                    ),
                colors = colors,
                shape = shape,
                focusedBorderThickness = outlineThickness.focused,
                unfocusedBorderThickness = outlineThickness.unfocused,
            )
        },
    )
}

@Composable
private fun RetroBevelTextFieldDecoration(
    value: String,
    innerTextField: @Composable () -> Unit,
    enabled: Boolean,
    singleLine: Boolean,
    visualTransformation: VisualTransformation,
    interactionSource: MutableInteractionSource,
    isError: Boolean,
    isFocused: Boolean,
    isHovered: Boolean,
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    shape: Shape,
    colors: TextFieldColors,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    highContrast: Boolean,
    retroBevel: RetroControlBevelTokens,
    focusRingStyle: FocusRingStyle,
) {
    val activeIndicatorColor = when {
        !enabled -> Color.Transparent
        isError -> colors.errorIndicatorColor
        isFocused -> colors.focusedIndicatorColor
        else -> Color.Transparent
    }
    val useDottedFocusStroke = resolveRetroTextFieldUsesDottedFocusStroke(
        isError = isError,
        isFocused = isFocused,
        focusRingStyle = focusRingStyle,
        highContrast = highContrast,
    )
    val bevelInset = resolveRetroTextFieldBevelInset(retroBevel, highContrast)
    val indicatorStrokeWidth = resolveThemedTextFieldBorderThickness(
        look = look,
        highContrast = highContrast,
        isFocused = isFocused,
        isHovered = isHovered,
        isError = isError,
    )
    val wellChromeModifier = Modifier
        .sunkenWellBevel(
            thickness = retroBevel.thickness,
            doubleBevel = retroBevel.doubleBevel,
        )
        .themedInteractiveStateOverlay(
            tokens = stateTokens,
            shape = shape,
            enabled = enabled,
            hovered = isHovered,
            borderWidth = indicatorStrokeWidth,
            drawBorder = look.shouldDrawInteractiveBorder() && !isError,
        )
        .drawWithContent {
            drawContent()
            if (activeIndicatorColor != Color.Transparent) {
                val strokePx = indicatorStrokeWidth.toPx()
                val insetPx = bevelInset.toPx() + strokePx / 2f
                val computed = computeInsetFocusOutline(
                    shape = shape,
                    size = size,
                    layoutDirection = layoutDirection,
                    density = this,
                    insetPx = insetPx,
                )
                if (computed != null) {
                    val stroke = Stroke(
                        width = strokePx,
                        pathEffect = if (useDottedFocusStroke && strokePx > 0f) {
                            PathEffect.dashPathEffect(floatArrayOf(strokePx, strokePx), phase = 0f)
                        } else {
                            null
                        },
                    )
                    val (outline, needsTranslation) = computed
                    if (needsTranslation) {
                        translate(left = insetPx, top = insetPx) {
                            drawOutline(
                                outline = outline,
                                color = activeIndicatorColor,
                                style = stroke,
                            )
                        }
                    } else {
                        drawOutline(
                            outline = outline,
                            color = activeIndicatorColor,
                            style = stroke,
                        )
                    }
                }
            }
        }
    val containerColors = colors.copy(
        focusedIndicatorColor = Color.Transparent,
        errorIndicatorColor = Color.Transparent,
    )
    StackedWellTextFieldDecoration(
        value = value,
        innerTextField = innerTextField,
        enabled = enabled,
        singleLine = singleLine,
        visualTransformation = visualTransformation,
        interactionSource = interactionSource,
        isError = isError,
        isFocused = isFocused,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        shape = shape,
        colors = colors,
        wellTestTag = RETRO_TEXT_FIELD_WELL_TAG,
        modifier = wellChromeModifier,
        containerColors = containerColors,
    )
}

/**
 * Resolves whether a Retro OS bevel text field should paint a dotted focus stroke, enforcing solid
 * focus strokes whenever [highContrast] is enabled even if [focusRingStyle] is
 * [FocusRingStyle.DOTTED].
 */
fun resolveRetroTextFieldUsesDottedFocusStroke(
    isError: Boolean,
    isFocused: Boolean,
    focusRingStyle: FocusRingStyle,
    highContrast: Boolean,
): Boolean = !highContrast && !isError && isFocused && focusRingStyle == FocusRingStyle.DOTTED

@Composable
private fun FrostedTextFieldDecoration(
    value: String,
    innerTextField: @Composable () -> Unit,
    enabled: Boolean,
    singleLine: Boolean,
    visualTransformation: VisualTransformation,
    interactionSource: MutableInteractionSource,
    isError: Boolean,
    isFocused: Boolean,
    isHovered: Boolean,
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    shape: Shape,
    colors: TextFieldColors,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    highContrast: Boolean,
    useShaderBackdrop: Boolean = true,
) {
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val baseContainer = resolveFrostedTextFieldBaseContainer(
        look = look,
        stateTokens = stateTokens,
        enabled = enabled,
        isError = isError,
    )
    val frostedRimColor = resolveFrostedTextFieldRimColor(
        look = look,
        stateTokens = stateTokens,
        enabled = enabled,
        isError = isError,
        isFocused = isFocused,
    )
    val frostedRimWidth = resolveThemedTextFieldBorderThickness(
        look = look,
        highContrast = highContrast,
        isFocused = isFocused,
        isHovered = isHovered,
        isError = isError,
    )
    val cornerSpec = resolveFrostedTextFieldCornerSpec(
        shape = shape,
        defaultCornerRadius = layout.cornerSmall.coerceAtLeast(10.dp),
    )
    val wellSurfaceModifier = (
        if (useShaderBackdrop) {
            Modifier
                .clip(shape)
                .themedLiquidGlass(
                    cornerRadius = cornerSpec.cornerRadius,
                    alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                    bottomCornerRadius = cornerSpec.bottomCornerRadius,
                    borderColor = frostedRimColor,
                    tintOverride = baseContainer,
                    rimWidth = frostedRimWidth,
                    cornerRadii = cornerSpec.cornerRadii,
                )
        } else {
            val insetFill = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = lp.isLight)
            Modifier
                .clip(shape)
                .background(if (enabled) insetFill else insetFill.copy(alpha = insetFill.alpha * 0.6f), shape)
                .border(width = frostedRimWidth, color = frostedRimColor, shape = shape)
        }
        ).themedInteractiveStateOverlay(
        tokens = stateTokens,
        shape = shape,
        enabled = enabled,
        hovered = isHovered,
        borderWidth = frostedRimWidth,
        drawBorder = !isError,
    )
    StackedWellTextFieldDecoration(
        value = value,
        innerTextField = innerTextField,
        enabled = enabled,
        singleLine = singleLine,
        visualTransformation = visualTransformation,
        interactionSource = interactionSource,
        isError = isError,
        isFocused = isFocused,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        shape = shape,
        colors = colors,
        wellTestTag = FROSTED_TEXT_FIELD_WELL_TAG,
        modifier = wellSurfaceModifier,
    )
}

@Composable
private fun MacAquaTextFieldDecoration(
    value: String,
    innerTextField: @Composable () -> Unit,
    enabled: Boolean,
    singleLine: Boolean,
    visualTransformation: VisualTransformation,
    interactionSource: MutableInteractionSource,
    isError: Boolean,
    isFocused: Boolean,
    isHovered: Boolean,
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    shape: Shape,
    colors: TextFieldColors,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    aquaColors: MacAquaTextFieldColors,
    glassEnabled: Boolean,
    highContrast: Boolean,
) {
    val wellFillColor = when {
        !enabled -> aquaColors.disabledContainerColor
        isError -> aquaColors.errorContainerColor
        else -> aquaColors.containerColor
    }
    val wellBorderColor = when {
        !enabled -> aquaColors.disabledBorderColor
        isError -> aquaColors.errorBorderColor
        isFocused -> aquaColors.focusedBorderColor
        else -> aquaColors.unfocusedBorderColor
    }
    val borderWidth = resolveThemedTextFieldBorderThickness(
        look = look,
        highContrast = highContrast,
        isFocused = isFocused,
        isHovered = isHovered,
        isError = isError,
        restingBaseWidth = 1.dp,
        focusedBaseWidth = 1.75.dp,
    )
    val policy = MacAquaAccessibilityPolicy.from(
        highContrast = highContrast,
        glassEnabled = glassEnabled,
    )
    val activeHaloColor = when {
        !enabled || !isFocused -> Color.Transparent
        isError -> aquaColors.errorFocusHaloColor
        else -> aquaColors.focusHaloColor
    }

    val wellChromeModifier = Modifier
        .drawBehind {
            if (activeHaloColor != Color.Transparent) {
                val outline = shape.createOutline(size, layoutDirection, this)
                if (policy.allowGelSpecular) {
                    drawOutline(
                        outline = outline,
                        color = activeHaloColor.copy(alpha = activeHaloColor.alpha * 0.55f),
                        style = Stroke(width = 7.dp.toPx()),
                    )
                    drawOutline(
                        outline = outline,
                        color = activeHaloColor,
                        style = Stroke(width = 3.5.dp.toPx()),
                    )
                } else {
                    drawOutline(
                        outline = outline,
                        color = activeHaloColor,
                        style = Stroke(width = 4.dp.toPx()),
                    )
                }
            }
        }
        .clip(shape)
        .background(color = wellFillColor, shape = shape)
        .drawWithContent {
            if (policy.allowGelSpecular && enabled && size.height > 0f) {
                val outline = shape.createOutline(size, layoutDirection, this)
                if (aquaColors.innerShadowColor.alpha > 0f) {
                    drawOutline(
                        outline = outline,
                        brush = Brush.verticalGradient(
                            colors = listOf(aquaColors.innerShadowColor, Color.Transparent),
                            startY = 0f,
                            endY = (size.height * 0.28f).coerceAtLeast(1f),
                        ),
                    )
                }
                if (aquaColors.bottomCatchlightColor.alpha > 0f) {
                    drawOutline(
                        outline = outline,
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.Transparent, aquaColors.bottomCatchlightColor),
                            startY = size.height * 0.78f,
                            endY = size.height,
                        ),
                    )
                }
            }
            drawContent()
        }
        .border(width = borderWidth, color = wellBorderColor, shape = shape)
        .themedInteractiveStateOverlay(
            tokens = stateTokens,
            shape = shape,
            enabled = enabled,
            hovered = isHovered,
            borderWidth = borderWidth,
            drawBorder = !isError,
        )

    StackedWellTextFieldDecoration(
        value = value,
        innerTextField = innerTextField,
        enabled = enabled,
        singleLine = singleLine,
        visualTransformation = visualTransformation,
        interactionSource = interactionSource,
        isError = isError,
        isFocused = isFocused,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        shape = shape,
        colors = colors,
        wellTestTag = MAC_AQUA_TEXT_FIELD_WELL_TAG,
        modifier = wellChromeModifier,
    )
}

@Composable
private fun Modifier.themedTextFieldChromeModifier(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    resolvedShape: Shape,
    enabled: Boolean = true,
): Modifier {
    val retroBevel = look.retroControlBevel
    return when {
        retroBevel.enabled -> sunkenWellBevel(
            thickness = retroBevel.thickness,
            doubleBevel = retroBevel.doubleBevel,
        )

        look.usesRetroBevelChrome() -> retroBevelChrome(
            look = look,
            polarity = RetroBevelPolarity.SUNKEN,
            doubleBevel = false,
        )

        look.usesSkeuomorphTactileBevel() -> {
            val layout = LocalLinkpointLayout.current
            val lp = LocalLinkpoint.current
            val highContrast = LocalHighContrastEnabled.current || look.highContrast
            val wellModifier = if (highContrast) {
                this
            } else {
                val recessedLighting = resolveSkeuomorphRecessedLighting(
                    isLight = lp.isLight,
                    scrim = colorScheme.scrim,
                    surfaceContainerLowest = colorScheme.surfaceContainerLowest,
                    specularHighlight = lp.specularHighlight,
                    highContrast = false,
                    enabled = enabled,
                )
                val wellBrush = skeuomorphRecessedWellBrush(recessedLighting)
                drawWithContent {
                    drawContent()
                    val outline = resolvedShape.createOutline(size, layoutDirection, this)
                    drawOutline(outline = outline, brush = wellBrush)
                }
            }
            wellModifier.skeuomorphRoundedBevelForShape(
                shape = resolvedShape,
                fallbackCornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                raised = false,
                drawRim = false,
                omitBottomEdgeWhenFlat = false,
                clipToShape = false,
                enabled = enabled,
            )
        }

        else -> this
    }
}

private fun resolveThemedTextFieldSupportingText(
    supportingText: (@Composable () -> Unit)?,
    errorMessage: String?,
): (@Composable () -> Unit)? {
    val nonBlankError = errorMessage?.takeIf { it.isNotBlank() }
    return when {
        supportingText != null && nonBlankError != null -> {
            {
                Box(modifier = Modifier.linkpointPoliteStatus()) {
                    supportingText()
                }
            }
        }

        supportingText != null -> supportingText

        nonBlankError != null -> {
            {
                ThemedInlineStatusText(
                    text = nonBlankError,
                    color = LocalContentColor.current,
                    style = LocalTextStyle.current,
                )
            }
        }

        else -> null
    }
}
