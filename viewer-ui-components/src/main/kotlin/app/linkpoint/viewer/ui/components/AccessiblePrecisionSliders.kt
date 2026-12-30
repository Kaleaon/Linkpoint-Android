package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
/**
 * Unlabeled, look-adapted slider wrapping [SkinSlider] with centralized [SliderHapticTracker],
 * [HapticEffect.SLIDER_STEP], and [UiInteractionSound.SLIDER_DETENT] detent feedback.
 *
 * Use this for inline bars, scrubbers, and custom-labeled rows where [ThemedLabeledSlider]'s
 * built-in header chrome is provided by the surrounding layout.
 */
@Composable
fun ThemedSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    playInteractionSound: Boolean = true,
    playHapticFeedback: Boolean = true,
) {
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val hapticTracker = remember(valueRange, steps) {
        SliderHapticTracker(initialValue = value, valueRange = valueRange, steps = steps)
    }
    SideEffect {
        hapticTracker.sync(value, valueRange, steps)
    }
    // ui-audio-primitive: AccessibleSlider wraps SkinSlider with detent UI audio
    SkinSlider(
        value = value,
        onValueChange = { next ->
            if (!enabled) return@SkinSlider
            if (hapticTracker.onUserValueChange(next, valueRange, steps)) {
                if (playHapticFeedback) {
                    performHaptic(HapticEffect.SLIDER_STEP)
                }
                if (playInteractionSound) {
                    performUiAudio(UiInteractionSound.SLIDER_DETENT)
                }
            }
            onValueChange(next)
        },
        modifier = modifier,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interactionSource,
    )
}

/**
 * Accessible labeled [Slider] exposing `contentDescription = label` and domain-formatted
 * `stateDescription` (`%`, `°`, `MB`, `mm`, `m`, `x`) so TalkBack announces both the control's
 * name and real-world value instead of raw normalized floats (WCAG 2.2 SC 4.1.2, ARIA6).
 *
 * When precision options ([precisionStep], [allowDirectInput], [defaultValue]) are supplied,
 * renders flanking 48dp `-` / `+` micro-steppers, a tappable bordered value readout pill that
 * opens a numeric entry [ThemedDialog], and double-tap reset to [defaultValue]. All precision
 * options default to disabled so compact non-studio callers preserve their existing layout.
 */
@Composable
fun ThemedLabeledSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    sliderModifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    unit: SliderValueUnit = SliderValueUnit.PERCENT,
    valueFormatter: ((Float) -> String)? = null,
    summary: String? = null,
    showHeader: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    precisionStep: Float? = null,
    defaultValue: Float? = null,
    allowDirectInput: Boolean = false,
    worldInput: TextInputFocusController? = null,
    testTagPrefix: String? = null,
    numericInputConfig: SliderNumericInputConfig? = null,
    onResetToBaseline: (() -> Unit)? = null,
    valueChipTestTag: String? = null,
    numericFieldTestTag: String? = null,
    resetButtonTestTag: String? = null,
    titleAccessory: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val hapticTracker = remember(valueRange, steps) {
        SliderHapticTracker(initialValue = value, valueRange = valueRange, steps = steps)
    }
    SideEffect {
        hapticTracker.sync(value, valueRange, steps)
    }
    val formattedValue = valueFormatter?.invoke(value)
        ?: AccessibleControlsDefaults.formatSliderValue(value, unit)
    val useValuePill = allowDirectInput || defaultValue != null
    val inputScale = if (
        unit == SliderValueUnit.PERCENT &&
        valueFormatter == null &&
        valueRange.start >= -0.0001f &&
        valueRange.endInclusive <= 1.0001f
    ) {
        100f
    } else {
        1f
    }
    var showNumericDialog by remember { mutableStateOf(false) }

    fun applyDiscreteValue(target: Float, effect: HapticEffect) {
        val clamped = target.coerceIn(valueRange.start, valueRange.endInclusive)
        performHaptic(effect)
        if (effect == HapticEffect.SLIDER_STEP) {
            performUiAudio(UiInteractionSound.SLIDER_DETENT)
        } else {
            performUiAudio(UiInteractionSound.BUTTON_TAP)
        }
        onValueChange(clamped)
        onValueChangeFinished?.invoke()
    }

    if (numericInputConfig == null && onResetToBaseline == null) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            if (showHeader) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Weight 2 vs the value's capped weight 1 below: an
                    // unweighted value sibling measured first starved this
                    // label into mid-word wraps at large font scales.
                    Row(
                        modifier = Modifier.weight(2f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (enabled) cs.onSurface else cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        titleAccessory?.invoke()
                    }
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    if (useValuePill) {
                        val pillCd = viewerStringResource("shell_slider_value_pill_cd", "Edit %1\$s value, currently %2\$s", label, formattedValue)
                        val resetActionLabel = viewerStringResource("shell_slider_reset_default_action", "Reset %1\$s to default", label)
                        val pillInteractionSource = remember { MutableInteractionSource() }
                        val pillShape = LocalLinkpointLook.current.tileShape
                        val pillTagModifier = if (testTagPrefix != null) {
                            Modifier.testTag("${testTagPrefix}_value_pill")
                        } else {
                            Modifier
                        }
                        Box(
                            contentAlignment = Alignment.CenterEnd,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .defaultMinSize(
                                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                                )
                                .then(pillTagModifier)
                                .linkpointFocusRingIndicator(pillInteractionSource, shape = pillShape)
                                .themedInteractiveState(
                                    interactionSource = pillInteractionSource,
                                    enabled = enabled,
                                    shape = pillShape,
                                )
                                // ui-audio-primitive: AccessibleHoldButton wraps combinedClickable with UI audio
                                .combinedClickable(
                                    interactionSource = pillInteractionSource,
                                    indication = LocalIndication.current,
                                    enabled = enabled,
                                    role = Role.Button,
                                    onClick = {
                                        if (allowDirectInput) {
                                            performHaptic(HapticEffect.CHIP_TAP)
                                            showNumericDialog = true
                                        }
                                    },
                                    onDoubleClick = if (defaultValue != null) {
                                        {
                                            applyDiscreteValue(defaultValue, HapticEffect.CONFIRM)
                                        }
                                    } else {
                                        null
                                    },
                                )
                                .semantics(mergeDescendants = true) {
                                    contentDescription = pillCd
                                    stateDescription = formattedValue
                                    if (defaultValue != null && enabled) {
                                        customActions = listOf(
                                            // applyDiscreteValue already emits BUTTON_TAP
                                            audioCustomAccessibilityAction(
                                                label = resetActionLabel,
                                                performUiAudio = performUiAudio,
                                                sound = null,
                                            ) {
                                                applyDiscreteValue(defaultValue, HapticEffect.CONFIRM)
                                                true
                                            },
                                        )
                                    }
                                },
                        ) {
                            val pillColors = rememberSliderNumericValueChipColors(
                                enabled = enabled,
                                colorScheme = cs,
                                border = LocalLinkpointLook.current.borderStroke(cs.outlineVariant),
                                containerColor = cs.surfaceContainerLowest,
                            )
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                containerColor = pillColors.containerColor,
                                contentColor = pillColors.contentColor,
                                border = pillColors.border,
                            ) {
                                val contentCs = MaterialTheme.colorScheme
                                Text(
                                    text = formattedValue,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (enabled) contentCs.primary else pillColors.contentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                                )
                            }
                        }
                    } else {
                        Text(
                            text = formattedValue,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (enabled) cs.primary else cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            SteppedSkinSlider(
                label = label,
                value = value,
                formattedValue = formattedValue,
                onValueChange = onValueChange,
                modifier = sliderModifier,
                valueRange = valueRange,
                steps = steps,
                enabled = enabled,
                onValueChangeFinished = onValueChangeFinished,
                precisionStep = precisionStep,
                testTagPrefix = testTagPrefix,
                stepperSpacing = 8.dp,
                hapticTracker = hapticTracker,
                performHaptic = performHaptic,
                performUiAudio = performUiAudio,
                onApplyDiscreteValue = ::applyDiscreteValue,
                onUserAdjustStart = null,
            )
        }
        if (showNumericDialog && allowDirectInput) {
            SliderNumericEntryDialog(
                label = label,
                currentValue = value,
                valueRange = valueRange,
                inputScale = inputScale,
                worldInput = worldInput,
                testTagPrefix = testTagPrefix,
                onDismiss = { showNumericDialog = false },
                onConfirm = { newValue ->
                    showNumericDialog = false
                    applyDiscreteValue(newValue, HapticEffect.CONFIRM)
                },
            )
        }
        return
    }

    var editing by remember { mutableStateOf(false) }
    var draftText by remember { mutableStateOf("") }
    var hadFocus by remember { mutableStateOf(false) }
    var explicitDismissPending by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val valueChipFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val inputModeManager = LocalInputModeManager.current
    val numericFocusController = numericInputConfig?.worldInput ?: LocalWorldInputController.current
    val numericFocusHandle = remember(editing, enabled, numericFocusController) {
        if (editing && enabled) numericFocusController?.let(::WorldTextInputFocusHandle) else null
    }
    DisposableEffect(numericFocusHandle) {
        onDispose { numericFocusHandle?.onDispose() }
    }

    LaunchedEffect(editing, enabled) {
        if (editing && enabled && numericInputConfig != null) {
            val _ = focusRequester.requestFocusSafely()
        } else if (explicitDismissPending) {
            // Removing the focused field from composition can transfer focus to
            // another text field (e.g. the studio search field), which would keep
            // worldInput.textInputFocused stuck true after explicit dismissal.
            // In non-touch keyboard mode return focus to the (non-text) value chip;
            // in touch mode clear focus directly because the clickable chip Box
            // rejects touch-mode requestFocus() without throwing.
            explicitDismissPending = false
            hadFocus = false
            if (enabled && inputModeManager.inputMode != InputMode.Touch) {
                val chipFocused = runCatching { valueChipFocusRequester.requestFocus() }.isSuccess
                if (!chipFocused) {
                    focusManager.clearFocus(force = true)
                }
            } else {
                focusManager.clearFocus(force = true)
            }
        } else {
            hadFocus = false
        }
    }

    fun dismissEditingExplicitly() {
        if (!editing) return
        explicitDismissPending = true
        editing = false
        numericFocusHandle?.onDispose()
        focusManager.clearFocus(force = true)
    }

    fun commitNumericDraft(explicitDismiss: Boolean) {
        if (!editing) return
        val config = numericInputConfig ?: return
        val parsed = AccessibleControlsDefaults.parseSliderNumericInput(draftText, config.mode)
        // Close the editor before clearing focus so the resulting blur cannot
        // re-enter commitNumericDraft through onFocusChanged.
        if (explicitDismiss) {
            explicitDismissPending = true
            editing = false
            numericFocusHandle?.onDispose()
            focusManager.clearFocus(force = true)
        } else {
            explicitDismissPending = false
            editing = false
            numericFocusHandle?.onDispose()
            hadFocus = false
        }
        if (parsed != null) {
            config.onNumericCommit(parsed)
        }
    }

    fun resetToDefault() {
        val target = defaultValue ?: return
        if (editing) {
            dismissEditingExplicitly()
        }
        val clamped = target.coerceIn(valueRange.start, valueRange.endInclusive)
        val config = numericInputConfig
        if (config != null) {
            performHaptic(HapticEffect.CONFIRM)
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            config.onNumericCommit(clamped)
        } else {
            applyDiscreteValue(clamped, HapticEffect.CONFIRM)
        }
    }

    val chipDisplayText = if (numericInputConfig != null && numericInputConfig.mode == SliderNumericInputMode.INTEGER_0_TO_100) {
        AccessibleControlsDefaults.formatSliderNumericInput(value, numericInputConfig.mode)
    } else {
        formattedValue
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            if (showHeader) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (enabled) cs.onSurface else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            SteppedSkinSlider(
                label = label,
                value = value,
                formattedValue = formattedValue,
                onValueChange = onValueChange,
                modifier = sliderModifier,
                valueRange = valueRange,
                steps = steps,
                enabled = enabled,
                onValueChangeFinished = onValueChangeFinished,
                precisionStep = precisionStep,
                testTagPrefix = testTagPrefix,
                stepperSpacing = 4.dp,
                hapticTracker = hapticTracker,
                performHaptic = performHaptic,
                performUiAudio = performUiAudio,
                onApplyDiscreteValue = ::applyDiscreteValue,
                onUserAdjustStart = { if (editing) dismissEditingExplicitly() },
            )
        }

        if (numericInputConfig != null) {
            if (editing && enabled) {
                val inputCd = viewerStringResource("settings_outfits_appearance_slider_numeric_input_cd", "%1\$s numeric value", label)
                val baseFieldModifier = Modifier
                    .widthIn(
                        min = if (numericInputConfig.mode == SliderNumericInputMode.SIGNED_METERS_2M) 84.dp else 68.dp,
                        max = if (numericInputConfig.mode == SliderNumericInputMode.SIGNED_METERS_2M) 104.dp else 84.dp,
                    )
                    .defaultMinSize(
                        minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    )
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState ->
                        if (editing) {
                            numericFocusHandle?.onFocusChanged(focusState.hasFocus)
                        }
                        // hasFocus (not isFocused): this modifier sits outside ThemedTextField,
                        // whose inner BasicTextField descendant holds the actual focus target.
                        if (focusState.hasFocus) {
                            hadFocus = true
                        } else if (hadFocus && editing) {
                            commitNumericDraft(explicitDismiss = false)
                        }
                    }
                    // ui-audio-quiet: Escape cancels inline numeric slider draft and restores focus
                    .onPreviewKeyEvent { keyEvent ->
                        if (shouldDismissOverlayOnKeyEvent(keyEvent.key, keyEvent.type, canDismiss = true)) {
                            dismissEditingExplicitly()
                            true
                        } else {
                            false
                        }
                    }
                    .then(numericFieldTestTag?.let { Modifier.testTag(it) } ?: Modifier)

                // This inline editor owns its world-focus handle explicitly. Keep
                // ThemedTextField's automatic soft-key tracking, but do not acquire a
                // second world-focus handle from the composition local.
                CompositionLocalProvider(LocalWorldInputController provides null) {
                    ThemedTextField(
                        value = draftText,
                        onValueChange = { next ->
                            draftText = AccessibleControlsDefaults.filterSliderNumericInput(next, numericInputConfig.mode)
                        },
                        accessibilityLabel = inputCd,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.labelMedium.copy(
                            textAlign = TextAlign.Center,
                            fontFeatureSettings = "tnum",
                        ),
                        keyboardOptions = AccessibleControlsDefaults.sliderNumericKeyboardOptions(
                            allowsNegative = numericInputConfig.mode == SliderNumericInputMode.SIGNED_METERS_2M,
                            allowsDecimal = numericInputConfig.mode == SliderNumericInputMode.SIGNED_METERS_2M,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { commitNumericDraft(explicitDismiss = true) },
                        ),
                        modifier = baseFieldModifier,
                    )
                }
            } else {
                SliderNumericValueChip(
                    label = label,
                    chipDisplayText = chipDisplayText,
                    formattedValue = formattedValue,
                    enabled = enabled,
                    hasDefaultValue = defaultValue != null,
                    valueChipTestTag = valueChipTestTag,
                    onEdit = {
                        draftText = AccessibleControlsDefaults.formatSliderNumericInput(value, numericInputConfig.mode)
                        hadFocus = false
                        explicitDismissPending = false
                        editing = true
                    },
                    onResetToDefault = ::resetToDefault,
                    modifier = Modifier.focusRequester(valueChipFocusRequester),
                )
            }
        }

        if (onResetToBaseline != null) {
            val look = LocalLinkpointLook.current
            val resetButtonShape = look.buttonShape
            val resetButtonContainerColor = resolveSliderControlContainerColor(
                look = look,
                colorScheme = cs,
            )
            val resetButtonBorder = resolveSliderResetButtonBorder(
                look = look,
                outlineColor = cs.outlineVariant,
            )
            val stateTokens = rememberThemedControlStateTokens()
            ThemedEntityIconButton(
                icon = LinkpointIcons.Action.Restart,
                actionLabel = viewerStringResource("settings_outfits_appearance_reset_slider_action", "Reset"),
                entityName = label,
                onClick = {
                    if (editing) {
                        dismissEditingExplicitly()
                    }
                    onResetToBaseline()
                },
                enabled = enabled,
                tint = if (enabled) cs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                modifier = Modifier
                    .let { base ->
                        if (resetButtonBorder != null) {
                            base.themedBorder(border = resetButtonBorder, shape = resetButtonShape)
                        } else {
                            base
                        }
                    }
                    .background(resetButtonContainerColor, resetButtonShape)
                    .then(resetButtonTestTag?.let { Modifier.testTag(it) } ?: Modifier),
            )
        } else if (numericInputConfig != null) {
            Spacer(Modifier.size(AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT))
        }
    }
}

@Composable
private fun SteppedSkinSlider(
    label: String,
    value: Float,
    formattedValue: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onValueChangeFinished: (() -> Unit)?,
    precisionStep: Float?,
    testTagPrefix: String?,
    stepperSpacing: Dp,
    hapticTracker: SliderHapticTracker,
    performHaptic: (HapticEffect) -> Unit,
    performUiAudio: (UiInteractionSound) -> Unit,
    onApplyDiscreteValue: (Float, HapticEffect) -> Unit,
    onUserAdjustStart: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val handleSliderValueChange: (Float) -> Unit = { next ->
        onUserAdjustStart?.invoke()
        if (hapticTracker.onUserValueChange(next, valueRange, steps)) {
            performHaptic(HapticEffect.SLIDER_STEP)
            performUiAudio(UiInteractionSound.SLIDER_DETENT)
        }
        onValueChange(next)
    }

    if (precisionStep != null && precisionStep > 0f) {
        val canDecrease = enabled && value > valueRange.start + 1e-5f
        val canIncrease = enabled && value < valueRange.endInclusive - 1e-5f
        val decCd = viewerStringResource("shell_slider_decrease_cd", "Decrease %1\$s", label)
        val incCd = viewerStringResource("shell_slider_increase_cd", "Increase %1\$s", label)
        val decTagModifier = if (testTagPrefix != null) {
            Modifier.testTag("${testTagPrefix}_step_dec")
        } else {
            Modifier
        }
        val incTagModifier = if (testTagPrefix != null) {
            Modifier.testTag("${testTagPrefix}_step_inc")
        } else {
            Modifier
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(stepperSpacing),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainer,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                val contentCs = MaterialTheme.colorScheme
                ThemedIconButton(
                    onClick = {
                        onUserAdjustStart?.invoke()
                        val next = stepPrecisionSliderValue(value, -precisionStep, valueRange)
                        onApplyDiscreteValue(next, HapticEffect.SLIDER_STEP)
                    },
                    enabled = canDecrease,
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                            minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        )
                        .then(decTagModifier),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Decrease,
                        contentDescription = decCd,
                        tint = if (canDecrease) contentCs.onSurface else stateTokens.iconButtonDisabledContentColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            // ui-audio-primitive: AccessibleLabeledSlider wraps SkinSlider with detent UI audio
            SkinSlider(
                value = value,
                onValueChange = handleSliderValueChange,
                valueRange = valueRange,
                steps = steps,
                enabled = enabled,
                onValueChangeFinished = onValueChangeFinished,
                modifier = modifier
                    .weight(1f)
                    .semantics(
                        properties = AccessibleControlsDefaults.buildSliderSemantics(
                            label = label,
                            formattedState = formattedValue,
                        ),
                    ),
            )
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainer,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                val frostedCs = MaterialTheme.colorScheme
                ThemedIconButton(
                    onClick = {
                        onUserAdjustStart?.invoke()
                        val next = stepPrecisionSliderValue(value, precisionStep, valueRange)
                        onApplyDiscreteValue(next, HapticEffect.SLIDER_STEP)
                    },
                    enabled = canIncrease,
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                            minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        )
                        .then(incTagModifier),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = incCd,
                        tint = if (canIncrease) frostedCs.onSurface else stateTokens.iconButtonDisabledContentColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    } else {
        // ui-audio-primitive: AccessibleCompactSlider wraps SkinSlider with detent UI audio
        SkinSlider(
            value = value,
            onValueChange = handleSliderValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
            modifier = modifier
                .fillMaxWidth()
                .semantics(
                    properties = AccessibleControlsDefaults.buildSliderSemantics(
                        label = label,
                        formattedState = formattedValue,
                    ),
                ),
        )
    }
}

fun stepPrecisionSliderValue(
    current: Float,
    delta: Float,
    valueRange: ClosedFloatingPointRange<Float>,
): Float {
    val raw = (current + delta).coerceIn(valueRange.start, valueRange.endInclusive)
    // Snap cleanly to avoid IEEE-754 drift (e.g. 0.01f + 0.02f = 0.030000001f).
    val stepAbs = kotlin.math.abs(delta)
    if (stepAbs <= 0f) return raw
    val scaled = kotlin.math.round((raw - valueRange.start) / stepAbs) * stepAbs + valueRange.start
    return scaled.coerceIn(valueRange.start, valueRange.endInclusive)
}

fun resolveSliderControlContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): Color = if (look.look.card == CardStyle.TONAL) {
    look.inputContainer
} else {
    colorScheme.surfaceContainerHigh
}

fun resolveSliderNumericValueChipShape(
    look: ResolvedLook,
): Shape = look.chipShape

fun resolveSliderResetButtonBorder(
    look: ResolvedLook,
    outlineColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(outlineColor)
}

fun resolveSliderNumericValueChipBorder(
    look: ResolvedLook,
    outlineColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(outlineColor)
}

@Composable
private fun SliderNumericValueChip(
    label: String,
    chipDisplayText: String,
    formattedValue: String,
    enabled: Boolean,
    hasDefaultValue: Boolean,
    valueChipTestTag: String?,
    onEdit: () -> Unit,
    onResetToDefault: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val performUiAudio = rememberUiAudioPerformer()
    val editCd = viewerStringResource("settings_outfits_appearance_edit_slider_value_cd", "Edit %1\$s value", label)
    val chipShape = resolveSliderNumericValueChipShape(look)
    val chipContainerColor = resolveSliderControlContainerColor(
        look = look,
        colorScheme = cs,
    )
    val chipBorder = resolveSliderNumericValueChipBorder(
        look = look,
        outlineColor = cs.outlineVariant,
    )
    if (hasDefaultValue) {
        val resetActionLabel = viewerStringResource("shell_slider_reset_default_action", "Reset %1\$s to default", label)
        val chipInteractionSource = remember { MutableInteractionSource() }
        val resolvedChipColors = rememberSliderNumericValueChipColors(
            enabled = enabled,
            colorScheme = cs,
            border = chipBorder,
            containerColor = chipContainerColor,
        )
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = chipShape,
            containerColor = resolvedChipColors.containerColor,
            contentColor = resolvedChipColors.contentColor,
            border = resolvedChipColors.border,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .themedInteractiveState(
                    interactionSource = chipInteractionSource,
                    enabled = enabled,
                    shape = chipShape,
                )
                .linkpointFocusRingIndicator(chipInteractionSource, shape = chipShape),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Box(
                contentAlignment = Alignment.Center,
                modifier = modifier
                    .defaultMinSize(
                        minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    )
                    // ui-audio-primitive: AccessibleActionTile wraps combinedClickable with UI audio
                    .combinedClickable(
                        interactionSource = chipInteractionSource,
                        indication = LocalIndication.current,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = {
                            if (enabled) {
                                performUiAudio(UiInteractionSound.BUTTON_TAP)
                                onEdit()
                            }
                        },
                        onDoubleClick = {
                            if (enabled) {
                                onResetToDefault()
                            }
                        },
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = editCd
                        stateDescription = formattedValue
                        if (enabled) {
                            customActions = listOf(
                                // onResetToDefault already emits BUTTON_TAP
                                audioCustomAccessibilityAction(
                                    label = resetActionLabel,
                                    performUiAudio = performUiAudio,
                                    sound = null,
                                ) {
                                    onResetToDefault()
                                    true
                                },
                            )
                        }
                    }
                    .then(valueChipTestTag?.let { Modifier.testTag(it) } ?: Modifier)
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            ) {
                Text(
                    text = chipDisplayText,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (enabled) contentCs.onSurface else contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        ThemedClickableSurface(
            onClick = {
                if (enabled) {
                    onEdit()
                }
            },
            enabled = enabled,
            shape = chipShape,
            color = chipContainerColor,
            border = chipBorder,
            modifier = modifier
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .semantics {
                    role = Role.Button
                    contentDescription = editCd
                    stateDescription = formattedValue
                }
                .then(valueChipTestTag?.let { Modifier.testTag(it) } ?: Modifier),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            ) {
                Text(
                    text = chipDisplayText,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (enabled) frostedCs.onSurface else frostedCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SliderNumericEntryDialog(
    label: String,
    currentValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    inputScale: Float,
    worldInput: TextInputFocusController?,
    testTagPrefix: String?,
    onDismiss: () -> Unit,
    onConfirm: (Float) -> Unit,
) {
    val performHaptic = rememberHapticPerformer()
    val minDisplay = valueRange.start * inputScale
    val maxDisplay = valueRange.endInclusive * inputScale
    val maxDecimals = if (inputScale >= 100f || (maxDisplay - minDisplay) >= 20f) 0 else 2
    val initialText = remember(currentValue, inputScale) {
        LocaleFormatters.formatTrimmedDecimal((currentValue * inputScale).toDouble(), maxDecimals = maxDecimals)
    }
    var text by remember(initialText) { mutableStateOf(initialText) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val minText = LocaleFormatters.formatTrimmedDecimal(minDisplay.toDouble(), maxDecimals = maxDecimals)
    val maxText = LocaleFormatters.formatTrimmedDecimal(maxDisplay.toDouble(), maxDecimals = maxDecimals)
    val invalidError = viewerStringResource("shell_slider_numeric_error_invalid", "Enter a valid number")
    val rangeError = viewerStringResource("shell_slider_numeric_error_range", "Value must be between %1\$s and %2\$s", minText, maxText)
    val inputTagModifier = if (testTagPrefix != null) {
        Modifier.testTag("${testTagPrefix}_numeric_input")
    } else {
        Modifier.testTag("slider_numeric_input")
    }
    val confirmTagModifier = if (testTagPrefix != null) {
        Modifier.testTag("${testTagPrefix}_numeric_confirm")
    } else {
        Modifier.testTag("slider_numeric_confirm")
    }

    ThemedDialog(
        title = viewerStringResource("shell_slider_numeric_dialog_title", "Set %1\$s", label),
        subtitle = viewerStringResource("shell_slider_numeric_dialog_range", "Valid range: %1\$s to %2\$s", minText, maxText),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
            ) {
                Text(viewerStringResource("shell_cancel_action", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    val parsed = LocaleFormatters.parseDecimalFloat(text)
                    when {
                        parsed == null || parsed.isNaN() || parsed.isInfinite() -> {
                            errorMessage = invalidError
                            performHaptic(HapticEffect.REJECT)
                        }

                        parsed < minDisplay - 1e-4f || parsed > maxDisplay + 1e-4f -> {
                            errorMessage = rangeError
                            performHaptic(HapticEffect.REJECT)
                        }

                        else -> {
                            val internalValue = (parsed / inputScale).coerceIn(
                                valueRange.start,
                                valueRange.endInclusive,
                            )
                            onConfirm(internalValue)
                        }
                    }
                },
                playInteractionSound = false,
                modifier = Modifier
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .then(confirmTagModifier),
            ) {
                Text(viewerStringResource("shell_apply_action", "Apply"))
            }
        },
    ) {
        ThemedTextField(
            value = text,
            onValueChange = {
                text = it
                if (errorMessage != null) errorMessage = null
            },
            label = { Text(viewerStringResource("shell_slider_numeric_dialog_label", "Value")) },
            singleLine = true,
            isError = errorMessage != null,
            supportingText = errorMessage?.let { err -> { Text(err) } },
            keyboardOptions = AccessibleControlsDefaults.sliderNumericKeyboardOptions(
                allowsNegative = valueRange.start < 0f,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                .then(inputTagModifier),
        )
    }
}
