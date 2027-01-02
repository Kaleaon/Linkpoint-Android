package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Shared accessible inline nearby-chat form wrapping [BasicTextField].
 *
 * Attaches a persistent localized `contentDescription` to the text field independent of placeholder
 * visibility (WCAG 2.2 SC 3.3.2 & SC 4.1.2) and wires a shared [MutableInteractionSource] into
 * [Modifier.linkpointFocusRingIndicator] on the enclosing form container so keyboard focus displays
 * a visible two-color focus ring (WCAG 2.2 SC 2.4.7).
 */
@Composable
fun DesktopInlineChatInput(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    minWidth: Dp,
    maxWidth: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onFocusChanged: (Boolean) -> Unit = {},
    onReturnFocusToViewport: () -> Unit = {},
    shape: Shape = LookResolver.resolveDesktopCornerShape(
        radius = LocalLinkpointLook.current.desktopAdaptation.taskbar.quickChatBorderRadius,
        isChamfer = LocalLinkpointLook.current.look.card == CardStyle.CHAMFER,
        chamferMode = LocalLinkpointLook.current.chamferMode,
    ),
    frameModifier: Modifier? = null,
    submitFrameModifier: Modifier = Modifier,
    submitSound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val useFrostedGlass = frameModifier == null &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val inputInteractionSource = remember { MutableInteractionSource() }
    val sayInteractionSource = remember { MutableInteractionSource() }
    val focusManager = LocalFocusManager.current
    val performUiAudio = LocalUiAudioFeedback.current
    var wasInputFocused by remember { mutableStateOf(false) }
    val isSayPressed = enabled && sayInteractionSource.collectIsPressedAsState().value
    val chatInputLabel = stringResource(UiComponentsR.string.shell_desktop_nearby_chat_label)
    val sayButtonDescription = stringResource(UiComponentsR.string.shell_desktop_send_nearby_chat_cd)
    val offlinePlaceholder = viewerStringResource("quick_reply_error_offline", "Offline — reconnect to send.")
    val hasCustomFrameModifier = frameModifier != null
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
    val quickChatRadius = look.desktopAdaptation.taskbar.quickChatBorderRadius
    val applyTreatment = !(hasCustomFrameModifier && look.surfaceTreatment == SurfaceTreatment.BEVEL) && !useFrostedGlass
    val sayAquaGelStyle = if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        resolveDesktopChatSayAquaGelStyle(
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled),
        )
    } else {
        null
    }
    val resolvedSubmitFrameModifier = if (
        submitFrameModifier == Modifier &&
        sayAquaGelStyle == null
    ) {
        when {
            look.retroControlBevel.enabled -> Modifier.retroBevelChrome(
                look = look,
                polarity = resolveRetroBevelPolarity(pressed = isSayPressed),
            )

            isSharpBevel -> Modifier.bevel3DFrame( // guardrail-allow-raw-bevel3d: non-retro sharp-bevel fallback
                sunken = isSayPressed,
                doubleBevel = false,
                cornerRadius = 0.dp,
            )

            isRoundedBevel -> Modifier.roundedTactileBevel(
                cornerRadii = SurfaceCornerRadii(
                    topStart = 0.dp,
                    bottomStart = 0.dp,
                    topEnd = quickChatRadius,
                    bottomEnd = quickChatRadius,
                ),
                raised = !isSayPressed,
                drawRim = false,
                enabled = enabled,
            )

            else -> Modifier
        }
    } else {
        submitFrameModifier
    }
    val sayPillShape = if (sayAquaGelStyle != null) {
        RoundedCornerShape(sayAquaGelStyle.cornerRadius)
    } else {
        shape
    }
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val resolvedTextColor = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = look.surfaceTreatment,
        containerColor = look.inputContainer,
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        isLight = lp.isLight,
        glassEnabled = glassEnabled,
        preferred = cs.onSurface,
        alternate = cs.onBackground,
        minRatio = look.textFloor,
        frostedAlpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
        frostedRefractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
        paletteOverlayColor = overlayColor,
        paletteOverlayOpacity = overlayOpacity,
        paletteOverlayBlendMode = overlayBlendMode,
    )
    val resolvedPlaceholderColor = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = look.surfaceTreatment,
        containerColor = look.inputContainer,
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        isLight = lp.isLight,
        glassEnabled = glassEnabled,
        preferred = cs.onSurfaceVariant,
        alternate = resolvedTextColor,
        minRatio = look.textFloor,
        frostedAlpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
        frostedRefractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
        paletteOverlayColor = overlayColor,
        paletteOverlayOpacity = overlayOpacity,
        paletteOverlayBlendMode = overlayBlendMode,
    )
    val disabledAlpha = if (look.highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
    } else {
        ThemedControlStateTokens.DISABLED_ALPHA
    }
    val effectiveTextColor = if (enabled) {
        resolvedTextColor
    } else {
        resolvedTextColor.copy(alpha = resolvedTextColor.alpha * disabledAlpha)
    }
    val effectivePlaceholderColor = if (enabled) {
        resolvedPlaceholderColor
    } else {
        resolvedPlaceholderColor.copy(alpha = resolvedPlaceholderColor.alpha * disabledAlpha)
    }

    val effectiveHeight = maxOf(height, DESKTOP_MIN_TARGET_SIZE)
    val density = LocalLinkpointDensity.current
    val leadingTextPadding = LookResolver.resolveDesktopCapsuleBarHorizontalPadding(
        layout = layout,
        basePadding = density.textButtonHorizontalPadding,
        barHeight = effectiveHeight,
        verticalPadding = density.microSpacing,
    )
    val useSplitRetroLayout = look.retroControlBevel.enabled || isSharpBevel
    val surfaceContainerColor = if (useFrostedGlass) {
        look.inputContainer.copy(alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA)
    } else {
        look.inputContainer
    }
    val contentCs = MaterialTheme.colorScheme

    val chatInputField: @Composable (Modifier) -> Unit = { fieldModifier ->
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            interactionSource = inputInteractionSource,
            textStyle = MaterialTheme.typography.labelSmall.copy(color = effectiveTextColor),
            cursorBrush = SolidColor(contentCs.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (enabled) onSubmit() }),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = effectiveHeight)
                        .padding(
                            start = leadingTextPadding,
                            end = density.textButtonHorizontalPadding,
                            top = density.microSpacing,
                            bottom = density.microSpacing,
                        ),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = if (enabled) {
                                viewerStringResource("shell_desktop_nearby_chat_placeholder", "Nearby Chat…")
                            } else {
                                offlinePlaceholder
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = effectivePlaceholderColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
            modifier = fieldModifier
                .defaultMinSize(minWidth = DESKTOP_MIN_TARGET_SIZE, minHeight = effectiveHeight)
                .fillMaxHeight()
                .themedInteractiveState(
                    interactionSource = inputInteractionSource,
                    enabled = enabled,
                    shape = shape,
                    pointerIcon = PointerIcon.Text,
                    drawBorder = false,
                )
                .semantics {
                    contentDescription = chatInputLabel
                }
                .autoWorldTextInputFocus()
                .onFocusChanged { focusState ->
                    val lostFocusWhileDisabled = wasInputFocused && !focusState.isFocused && !enabled
                    wasInputFocused = focusState.isFocused
                    onFocusChanged(focusState.isFocused)
                    if (lostFocusWhileDisabled) {
                        onReturnFocusToViewport()
                    }
                }
                .onPreviewKeyEvent { keyEvent ->
                    when {
                        enabled && handleInlineTextFieldEnterKeyEvent(
                            keyEvent = keyEvent,
                            singleLine = true,
                            onSubmit = {
                                submitSound?.let { performUiAudio(it) }
                                onSubmit()
                            },
                        ) -> true

                        keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape -> {
                            focusManager.clearFocus(force = true)
                            onReturnFocusToViewport()
                            true
                        }

                        else -> false
                    }
                }
                .testTag("desktop_taskbar_chat_input"),
        )
    }

    val saySubmitButton: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = DESKTOP_MIN_TARGET_SIZE, minHeight = effectiveHeight)
                .fillMaxHeight()
                .then(
                    when {
                        !enabled ->
                            Modifier
                                .clip(sayPillShape)
                                .background(stateTokens.buttonPrimaryDisabledContainerColor)

                        sayAquaGelStyle != null ->
                            Modifier
                                .clip(sayPillShape)
                                .macAquaGel(
                                    base = sayAquaGelStyle.base,
                                    highlight = sayAquaGelStyle.highlight,
                                    cornerRadius = sayAquaGelStyle.cornerRadius,
                                )

                        else -> Modifier.background(contentCs.primary)
                    },
                )
                .linkpointFocusRingIndicator(interactionSource = sayInteractionSource, shape = sayPillShape)
                .then(resolvedSubmitFrameModifier)
                .semantics {
                    contentDescription = sayButtonDescription
                }
                .themedInteractiveState(
                    interactionSource = sayInteractionSource,
                    enabled = enabled,
                    shape = sayPillShape,
                    pointerIcon = PointerIcon.Hand,
                    drawBorder = sayAquaGelStyle == null &&
                        submitFrameModifier == Modifier &&
                        !look.retroControlBevel.enabled &&
                        !isSharpBevel &&
                        !isRoundedBevel,
                )
                .audioClickable(
                    interactionSource = sayInteractionSource,
                    indication = ripple(),
                    enabled = enabled,
                    role = Role.Button,
                    sound = submitSound,
                    onClick = onSubmit,
                )
                .padding(
                    horizontal = LocalLinkpointDensity.current.listSpacing,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                )
                .testTag("desktop_taskbar_chat_say"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(UiComponentsR.string.shell_desktop_say_button),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (enabled) {
                    sayAquaGelStyle?.contentColor ?: contentCs.onPrimary
                } else {
                    stateTokens.buttonPrimaryDisabledContentColor
                },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (useSplitRetroLayout) {
        Row(
            modifier = modifier
                .widthIn(min = minWidth, max = maxWidth)
                .heightIn(min = effectiveHeight)
                .height(IntrinsicSize.Min)
                .testTag("desktop_taskbar_chat_form"),
            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSurface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = effectiveHeight)
                    .fillMaxHeight()
                    // Only the actual text field observes the input hover/press state; the well keeps focus feedback.
                    .linkpointFocusRingIndicator(interactionSource = inputInteractionSource, shape = shape)
                    .then(frameModifier ?: Modifier)
                    .testTag("desktop_taskbar_chat_input_well"),
                role = ThemedSurfaceRole.BADGE,
                shape = shape,
                containerColor = surfaceContainerColor,
                contentColor = effectiveTextColor,
                useDefaultBorder = !hasCustomFrameModifier && !isSharpBevel,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                applySurfaceTreatment = applyTreatment,
                bevelRaised = false,
                enabled = enabled,
            ) {
                chatInputField(Modifier.fillMaxWidth())
            }
            saySubmitButton()
        }
    } else {
        ThemedSurface(
            modifier = modifier
                .widthIn(min = minWidth, max = maxWidth)
                .heightIn(min = effectiveHeight)
                .height(IntrinsicSize.Min)
                // Only the actual text field observes the input hover/press state; the form keeps focus feedback.
                .linkpointFocusRingIndicator(interactionSource = inputInteractionSource, shape = shape)
                .then(frameModifier ?: Modifier)
                .testTag("desktop_taskbar_chat_form"),
            role = ThemedSurfaceRole.BADGE,
            shape = shape,
            containerColor = surfaceContainerColor,
            contentColor = effectiveTextColor,
            useDefaultBorder = !hasCustomFrameModifier && !isSharpBevel,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            applySurfaceTreatment = applyTreatment,
            bevelRaised = false,
            enabled = enabled,
        ) {
            Row(
                modifier = Modifier.height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                chatInputField(Modifier.weight(1f))
                saySubmitButton()
            }
        }
    }
}

/**
 * Resolves the border for [DesktopMenuBarTrigger] from [look].
 * Omits the flat border when a custom [hasCustomFrameModifier] (such as Win95 3D bevels) is
 * supplied, under sharp retro [SurfaceTreatment.BEVEL] packs, when the trigger is idle-transparent,
 * or under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`, where [ResolvedLook.panelBorder]
 * is `null`). Otherwise returns a [ResolvedLook.borderStroke] using [expandedColor] when
 * [expanded] or [idleColor] when collapsed.
 */
fun resolveDesktopMenuBarTriggerBorder(
    look: ResolvedLook,
    expanded: Boolean,
    expandedColor: Color,
    idleColor: Color,
    hasCustomFrameModifier: Boolean = false,
    isSharpBevel: Boolean = LookResolver.isSharpBevel(look),
    isIdleTransparent: Boolean = false,
): BorderStroke? = when {
    hasCustomFrameModifier ||
        isSharpBevel ||
        isIdleTransparent ||
        (look.look.card == CardStyle.TONAL && look.panelBorder == null) -> null

    expanded -> look.borderStroke(expandedColor, width = look.controlBorderWidth)

    else -> look.borderStroke(idleColor, width = look.controlBorderWidth)
}

/**
 * Resolves the border for [DesktopInlineChatInput] from [look].
 * Omits the flat border when a custom [hasCustomFrameModifier] is supplied, under sharp retro
 * [SurfaceTreatment.BEVEL] packs, or under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`,
 * where [ResolvedLook.panelBorder] is `null`, relying on the filled [ResolvedLook.inputContainer]
 * and keyboard focus ring). Otherwise preserves [ResolvedLook.borderStroke] with [outlineColor].
 */
fun resolveDesktopInlineChatInputBorder(
    look: ResolvedLook,
    outlineColor: Color,
    hasCustomFrameModifier: Boolean = false,
    isSharpBevel: Boolean = LookResolver.isSharpBevel(look),
): BorderStroke? = if (
    hasCustomFrameModifier ||
    isSharpBevel ||
    (look.look.card == CardStyle.TONAL && look.panelBorder == null)
) {
    null
} else {
    look.borderStroke(outlineColor)
}

/**
 * Resolves the border width for desktop taskbar pills and toggle/dock buttons from [look].
 * Borderless [CardStyle.TONAL] layouts (`M3_EXPRESSIVE`, where [ResolvedLook.panelBorder] is
 * `null`) return `0.dp` so taskbar controls stay borderless and rely on tonal container fills,
 * focus dots, check indicators, and keyboard focus rings. Sharp [CardStyle.BOX] and
 * [CardStyle.FLAT] layouts (such as Brutalist, Terminal, and Metro) keep their canonical
 * [ResolvedLook.controlBorderWidth] across both active and inactive states. In High Contrast mode,
 * other active controls (including sharp [CardStyle.RULE] packs like Swiss Grid and Art Deco)
 * step up to `maxOf(3.dp, look.controlBorderWidth + 1.dp)` so active controls stand out from `2.dp`
 * inactive borders. In standard mode, sharp [CardStyle.RULE] layouts keep their `1.dp` hairline
 * [ResolvedLook.controlBorderWidth], while other layouts emphasize active controls with a thicker
 * `2.dp` border.
 */
fun resolveDesktopTaskbarControlBorderWidth(
    look: ResolvedLook,
    isActive: Boolean,
): Dp {
    if (look.look.card == CardStyle.TONAL && look.panelBorder == null) {
        return 0.dp
    }
    val isSharpFlatOrBox = (look.look.card == CardStyle.BOX || look.look.card == CardStyle.FLAT) &&
        look.cornerProfile == CornerProfile.SHARP
    val isSharpRule = look.look.card == CardStyle.RULE &&
        look.cornerProfile == CornerProfile.SHARP
    return when {
        isSharpFlatOrBox -> look.controlBorderWidth
        isActive && look.highContrast -> maxOf(3.dp, look.controlBorderWidth + 1.dp)
        isSharpRule -> look.controlBorderWidth
        isActive -> maxOf(2.dp, look.controlBorderWidth)
        else -> look.controlBorderWidth
    }
}

/**
 * Resolves the leading focus indicator shape for [DesktopTaskbarWindowPill] from [look].
 * [CardStyle.CHAMFER] layouts use [CutCornerShape] (`2.dp`);
 * sharp [CardStyle.BOX], [CardStyle.FLAT], [CardStyle.BEVEL], and [CardStyle.RULE] layouts (such
 * as Brutalist, Terminal, Metro, Win95, and Art Deco) use [RectangleShape] to preserve their 0dp
 * sharp grid; sharp [CardStyle.QUIET] layouts (Press) use [RoundedCornerShape] (`2.dp`) to match
 * their micro-radius controls; other layouts use [CircleShape].
 */
fun resolveDesktopTaskbarFocusIndicatorShape(look: ResolvedLook): Shape = LookResolver.desktopTaskbarFocusIndicatorShapeFor(look)

/**
 * Pure, JVM-testable resolver for the Mac OS Aqua desktop taskbar SAY pill button.
 * Delegates to [resolveMacAquaGelStyle] using [policy] so highlight alpha is attenuated against
 * [macAquaGelSpecularPeak] to maintain [MacAquaAccessibilityPolicy.textFloor] label contrast.
 */
fun resolveDesktopChatSayAquaGelStyle(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaGelStyle = resolveMacAquaGelStyle(
    containerColor = colorScheme.primary,
    primary = colorScheme.primary,
    scrim = colorScheme.scrim,
    specularHighlight = specularHighlight,
    foreground = colorScheme.onPrimary,
    alternateForeground = colorScheme.onSurface,
    minContrastRatio = policy.textFloor,
    cornerRadius = 999.dp,
    allowSpecular = policy.allowGelSpecular,
)

data class MacAquaControlGelColors(
    val base: Color,
    val highlight: Color,
    val contentColor: Color,
)

/**
 * Pure, JVM-testable resolver for Mac OS Aqua liquid-gel active taskbar controls.
 * Delegates to [resolveMacAquaGelStyle] using [policy] so light containers are grounded and
 * specular highlight alpha is attenuated against [macAquaGelSpecularPeak] to guarantee
 * [MacAquaAccessibilityPolicy.textFloor] contrast for label and indicator content.
 */
fun resolveMacAquaControlGelColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaControlGelColors {
    val gel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primaryContainer,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = colorScheme.onPrimaryContainer,
        alternateForeground = colorScheme.onPrimary,
        minContrastRatio = policy.textFloor,
        cornerRadius = 999.dp,
        allowSpecular = policy.allowGelSpecular,
    )
    return MacAquaControlGelColors(
        base = gel.base,
        highlight = gel.highlight,
        contentColor = requireNotNull(gel.contentColor),
    )
}
