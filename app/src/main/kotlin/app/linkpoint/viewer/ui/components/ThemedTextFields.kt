package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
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
    ThemedTextFieldShell(
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        supportingText = supportingText,
        isError = isError,
        errorMessage = errorMessage,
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
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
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
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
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
    ThemedTextFieldShell(
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        supportingText = supportingText,
        isError = isError,
        errorMessage = errorMessage,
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
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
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
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            interactionSource = interactionSource,
            shape = resolvedShape,
            colors = colors,
        )
    }
}

internal const val RETRO_TEXT_FIELD_WELL_TAG = "retro_text_field_well"
private const val RETRO_FIELD_LABEL_LAYOUT_ID = "retro_field_label"
private const val RETRO_FIELD_WELL_LAYOUT_ID = "retro_field_well"
private const val RETRO_FIELD_SUPPORTING_LAYOUT_ID = "retro_field_supporting"

internal const val FROSTED_TEXT_FIELD_WELL_TAG = "frosted_text_field_well"
private const val FROSTED_FIELD_LABEL_LAYOUT_ID = "frosted_field_label"
private const val FROSTED_FIELD_WELL_LAYOUT_ID = "frosted_field_well"
private const val FROSTED_FIELD_SUPPORTING_LAYOUT_ID = "frosted_field_supporting"

internal fun resolveRetroBevelLabelColor(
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

internal fun resolveRetroBevelSupportingTextColor(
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
    val glassEnabled = LocalGlassEffectsEnabled.current
    val frostedMode = rememberFrostedControlSurfaceMode(look = look, glassEnabled = glassEnabled)
    val useFrostedGlass = frostedMode == FrostedControlSurfaceMode.STANDALONE_GLASS
    val useNestedFrostedInset = frostedMode == FrostedControlSurfaceMode.NESTED_INSET
    val useFrostedDecoration = useFrostedGlass || useNestedFrostedInset
    val retroBevel = look.retroControlBevel
    val useRetroBevel = retroBevel.enabled
    val resolvedShape = shape ?: look.inputShape
    val effectiveIsError = isError || !errorMessage.isNullOrBlank()
    val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = LocalHighContrastEnabled.current)
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused = if (useFrostedDecoration || useRetroBevel) {
        interactionSource.collectIsFocusedAsState().value
    } else {
        false
    }
    val resolvedSupportingText = resolveThemedTextFieldSupportingText(
        supportingText = supportingText,
        errorMessage = errorMessage,
    )
    val colors = resolveThemedTextFieldColors(
        look = look,
        colorScheme = cs,
        useFrostedGlass = useFrostedDecoration,
        forceOpaqueContainer = frostedMode == FrostedControlSurfaceMode.OPAQUE_FALLBACK,
        useNestedFrostedInset = useNestedFrostedInset,
    )
    if (useRetroBevel || useFrostedDecoration) {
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
        val decoratedModifier = modifier
            .then(if (!readOnly) Modifier.autoWorldTextInputFocus() else Modifier)
            .linkpointFieldLabel(accessibilityLabel)
            .linkpointFieldError(errorMessage)
            .semantics(mergeDescendants = true) {}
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
                if (useRetroBevel) {
                    RetroBevelTextFieldDecoration(
                        value = valueText,
                        innerTextField = innerTextField,
                        enabled = enabled,
                        singleLine = singleLine,
                        visualTransformation = visualTransformation,
                        interactionSource = interactionSource,
                        isError = effectiveIsError,
                        isFocused = isFocused,
                        label = label,
                        placeholder = placeholder,
                        leadingIcon = leadingIcon,
                        trailingIcon = trailingIcon,
                        supportingText = resolvedSupportingText,
                        shape = resolvedShape,
                        colors = fieldColors,
                        retroBevel = retroBevel,
                    )
                } else {
                    FrostedTextFieldDecoration(
                        value = valueText,
                        innerTextField = innerTextField,
                        enabled = enabled,
                        singleLine = singleLine,
                        visualTransformation = visualTransformation,
                        interactionSource = interactionSource,
                        isError = effectiveIsError,
                        isFocused = isFocused,
                        label = label,
                        placeholder = placeholder,
                        leadingIcon = leadingIcon,
                        trailingIcon = trailingIcon,
                        supportingText = resolvedSupportingText,
                        shape = resolvedShape,
                        colors = fieldColors,
                        look = look,
                        stateTokens = stateTokens,
                        useShaderBackdrop = useFrostedGlass,
                    )
                }
            }
        }
    } else {
        val resolvedModifier = modifier
            .then(if (!readOnly) Modifier.autoWorldTextInputFocus() else Modifier)
            .linkpointFieldLabel(accessibilityLabel)
            .linkpointFieldError(errorMessage)
            .themedTextFieldChromeModifier(
                look = look,
                colorScheme = cs,
                resolvedShape = resolvedShape,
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
private fun RetroBevelTextFieldDecoration(
    value: String,
    innerTextField: @Composable () -> Unit,
    enabled: Boolean,
    singleLine: Boolean,
    visualTransformation: VisualTransformation,
    interactionSource: MutableInteractionSource,
    isError: Boolean,
    isFocused: Boolean,
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    shape: Shape,
    colors: TextFieldColors,
    retroBevel: RetroControlBevelTokens,
) {
    val activeBorderColor = when {
        !enabled -> Color.Transparent
        isError -> colors.errorIndicatorColor
        isFocused -> colors.focusedIndicatorColor
        else -> Color.Transparent
    }
    Layout(
        content = {
            if (label != null) {
                val labelColor = resolveRetroBevelLabelColor(
                    colors = colors,
                    enabled = enabled,
                    isError = isError,
                    isFocused = isFocused,
                )
                Box(modifier = Modifier.layoutId(RETRO_FIELD_LABEL_LAYOUT_ID)) {
                    CompositionLocalProvider(
                        LocalContentColor provides labelColor,
                        LocalTextStyle provides MaterialTheme.typography.labelMedium,
                    ) {
                        label()
                    }
                }
            }
            Box(
                modifier = Modifier
                    .layoutId(RETRO_FIELD_WELL_LAYOUT_ID)
                    .testTag(RETRO_TEXT_FIELD_WELL_TAG)
                    .defaultMinSize(
                        minWidth = OutlinedTextFieldDefaults.MinWidth,
                        minHeight = OutlinedTextFieldDefaults.MinHeight,
                    )
                    .then(
                        if (activeBorderColor != Color.Transparent) {
                            Modifier.border(
                                width = OutlinedTextFieldDefaults.FocusedBorderThickness,
                                color = activeBorderColor,
                                shape = shape,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .sunkenWellBevel(
                        thickness = retroBevel.thickness,
                        doubleBevel = retroBevel.doubleBevel,
                    ),
                propagateMinConstraints = true,
            ) {
                OutlinedTextFieldDefaults.DecorationBox(
                    value = value,
                    visualTransformation = visualTransformation,
                    innerTextField = innerTextField,
                    placeholder = placeholder,
                    label = null,
                    leadingIcon = leadingIcon,
                    trailingIcon = trailingIcon,
                    supportingText = null,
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
                            colors = colors,
                            shape = shape,
                        )
                    },
                )
            }
            if (supportingText != null) {
                val supportingColor = resolveRetroBevelSupportingTextColor(
                    colors = colors,
                    enabled = enabled,
                    isError = isError,
                    isFocused = isFocused,
                )
                Box(modifier = Modifier.layoutId(RETRO_FIELD_SUPPORTING_LAYOUT_ID)) {
                    CompositionLocalProvider(
                        LocalContentColor provides supportingColor,
                        LocalTextStyle provides MaterialTheme.typography.bodySmall,
                    ) {
                        supportingText()
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val gapPx = 4.dp.roundToPx()
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val labelPlaceable = measurables
            .firstOrNull { it.layoutId == RETRO_FIELD_LABEL_LAYOUT_ID }
            ?.measure(looseConstraints)
        val labelBlockHeight = if (labelPlaceable != null) labelPlaceable.height + gapPx else 0
        val remainingWellMaxHeight = if (constraints.hasBoundedHeight) {
            (constraints.maxHeight - labelBlockHeight).coerceAtLeast(0)
        } else {
            Constraints.Infinity
        }
        val wellConstraints = constraints.copy(
            minHeight = 0,
            maxHeight = remainingWellMaxHeight,
        )
        val wellPlaceable = measurables
            .first { it.layoutId == RETRO_FIELD_WELL_LAYOUT_ID }
            .measure(wellConstraints)
        val supportingMaxHeight = if (constraints.hasBoundedHeight) {
            (constraints.maxHeight - labelBlockHeight - wellPlaceable.height - gapPx).coerceAtLeast(0)
        } else {
            Constraints.Infinity
        }
        val supportingPlaceable = measurables
            .firstOrNull { it.layoutId == RETRO_FIELD_SUPPORTING_LAYOUT_ID }
            ?.measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = wellPlaceable.width,
                    minHeight = 0,
                    maxHeight = supportingMaxHeight,
                ),
            )
        val supportingBlockHeight = if (supportingPlaceable != null) gapPx + supportingPlaceable.height else 0
        val totalWidth = maxOf(
            labelPlaceable?.width ?: 0,
            wellPlaceable.width,
            supportingPlaceable?.width ?: 0,
        ).coerceIn(constraints.minWidth, constraints.maxWidth)
        val totalHeight = (labelBlockHeight + wellPlaceable.height + supportingBlockHeight)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(totalWidth, totalHeight) {
            var y = 0
            if (labelPlaceable != null) {
                labelPlaceable.placeRelative(0, y)
                y += labelPlaceable.height + gapPx
            }
            wellPlaceable.placeRelative(0, y)
            y += wellPlaceable.height
            if (supportingPlaceable != null) {
                y += gapPx
                supportingPlaceable.placeRelative(0, y)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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
    label: (@Composable () -> Unit)?,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    supportingText: (@Composable () -> Unit)?,
    shape: Shape,
    colors: TextFieldColors,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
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
    val frostedRimWidth = if (isError || isFocused) 2.dp else look.controlBorderWidth
    val cornerSpec = resolveFrostedTextFieldCornerSpec(
        shape = shape,
        defaultCornerRadius = layout.cornerSmall.coerceAtLeast(10.dp),
    )
    val wellSurfaceModifier = if (useShaderBackdrop) {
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
    Layout(
        content = {
            if (label != null) {
                val labelColor = resolveRetroBevelLabelColor(
                    colors = colors,
                    enabled = enabled,
                    isError = isError,
                    isFocused = isFocused,
                )
                Box(modifier = Modifier.layoutId(FROSTED_FIELD_LABEL_LAYOUT_ID)) {
                    CompositionLocalProvider(
                        LocalContentColor provides labelColor,
                        LocalTextStyle provides MaterialTheme.typography.labelMedium,
                    ) {
                        label()
                    }
                }
            }
            Box(
                modifier = Modifier
                    .layoutId(FROSTED_FIELD_WELL_LAYOUT_ID)
                    .testTag(FROSTED_TEXT_FIELD_WELL_TAG)
                    .defaultMinSize(
                        minWidth = OutlinedTextFieldDefaults.MinWidth,
                        minHeight = OutlinedTextFieldDefaults.MinHeight,
                    )
                    .then(wellSurfaceModifier),
                propagateMinConstraints = true,
            ) {
                OutlinedTextFieldDefaults.DecorationBox(
                    value = value,
                    visualTransformation = visualTransformation,
                    innerTextField = innerTextField,
                    placeholder = placeholder,
                    label = null,
                    leadingIcon = leadingIcon,
                    trailingIcon = trailingIcon,
                    supportingText = null,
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
                            colors = colors,
                            shape = shape,
                        )
                    },
                )
            }
            if (supportingText != null) {
                val supportingColor = resolveRetroBevelSupportingTextColor(
                    colors = colors,
                    enabled = enabled,
                    isError = isError,
                    isFocused = isFocused,
                )
                Box(modifier = Modifier.layoutId(FROSTED_FIELD_SUPPORTING_LAYOUT_ID)) {
                    CompositionLocalProvider(
                        LocalContentColor provides supportingColor,
                        LocalTextStyle provides MaterialTheme.typography.bodySmall,
                    ) {
                        supportingText()
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val gapPx = 4.dp.roundToPx()
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val labelPlaceable = measurables
            .firstOrNull { it.layoutId == FROSTED_FIELD_LABEL_LAYOUT_ID }
            ?.measure(looseConstraints)
        val labelBlockHeight = if (labelPlaceable != null) labelPlaceable.height + gapPx else 0
        val remainingWellMaxHeight = if (constraints.hasBoundedHeight) {
            (constraints.maxHeight - labelBlockHeight).coerceAtLeast(0)
        } else {
            Constraints.Infinity
        }
        val wellConstraints = constraints.copy(
            minHeight = 0,
            maxHeight = remainingWellMaxHeight,
        )
        val wellPlaceable = measurables
            .first { it.layoutId == FROSTED_FIELD_WELL_LAYOUT_ID }
            .measure(wellConstraints)
        val supportingMaxHeight = if (constraints.hasBoundedHeight) {
            (constraints.maxHeight - labelBlockHeight - wellPlaceable.height - gapPx).coerceAtLeast(0)
        } else {
            Constraints.Infinity
        }
        val supportingPlaceable = measurables
            .firstOrNull { it.layoutId == FROSTED_FIELD_SUPPORTING_LAYOUT_ID }
            ?.measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = wellPlaceable.width,
                    minHeight = 0,
                    maxHeight = supportingMaxHeight,
                ),
            )
        val supportingBlockHeight = if (supportingPlaceable != null) gapPx + supportingPlaceable.height else 0
        val totalWidth = maxOf(
            labelPlaceable?.width ?: 0,
            wellPlaceable.width,
            supportingPlaceable?.width ?: 0,
        ).coerceIn(constraints.minWidth, constraints.maxWidth)
        val totalHeight = (labelBlockHeight + wellPlaceable.height + supportingBlockHeight)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(totalWidth, totalHeight) {
            var y = 0
            if (labelPlaceable != null) {
                labelPlaceable.placeRelative(0, y)
                y += labelPlaceable.height + gapPx
            }
            wellPlaceable.placeRelative(0, y)
            y += wellPlaceable.height
            if (supportingPlaceable != null) {
                y += gapPx
                supportingPlaceable.placeRelative(0, y)
            }
        }
    }
}

@Composable
private fun Modifier.themedTextFieldChromeModifier(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    resolvedShape: Shape,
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
            val recessedLighting = resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = colorScheme.scrim,
                surfaceContainerLowest = colorScheme.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            )
            val wellBrush = skeuomorphRecessedWellBrush(recessedLighting)
            val wellCornerRadius = if (resolvedShape == RectangleShape) {
                0.dp
            } else {
                layout.cornerSmall.coerceAtLeast(8.dp)
            }
            drawWithContent {
                drawContent()
                val outline = resolvedShape.createOutline(size, layoutDirection, this)
                drawOutline(outline = outline, brush = wellBrush)
            }
                .roundedTactileBevel(
                    cornerRadius = wellCornerRadius,
                    raised = false,
                    drawRim = false,
                )
        }

        else -> this
    }
}

@Composable
internal fun resolveThemedTextFieldColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    useFrostedGlass: Boolean = false,
    forceOpaqueContainer: Boolean = false,
    useNestedFrostedInset: Boolean = false,
): TextFieldColors {
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = ThemedControlStateTokens.resolve(look, colorScheme, highContrast = highContrast)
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
    val suppressFlatOutline = look.retroControlBevel.enabled || useFrostedGlass || look.look.card == CardStyle.TONAL
    val focusedContainer = when {
        useFrostedGlass -> Color.Transparent
        forceOpaqueContainer -> look.inputContainer.copy(alpha = 1f)
        else -> look.inputContainer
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
        unfocusedContainerColor = focusedContainer,
        disabledContainerColor = disabledContainer,
        errorContainerColor = errorContainer,
        focusedBorderColor = if (useFrostedGlass) Color.Transparent else look.inputFocusedBorder,
        unfocusedBorderColor = if (suppressFlatOutline) Color.Transparent else look.inputUnfocusedBorder,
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
