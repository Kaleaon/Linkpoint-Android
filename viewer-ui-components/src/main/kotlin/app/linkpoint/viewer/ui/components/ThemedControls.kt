package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemColors
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SkinProgressStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Semantic look-driven button wrapper replacing raw Material 3 `Button`, `FilledTonalButton`,
 * `OutlinedButton`, and `TextButton` across screen files.
 *
 * Reads [LocalLinkpointLook] for shape, borders, and WCAG 2.2 AA verified colors, while
 * guaranteeing >= 48dp minimum touch target size and TalkBack `Role.Button` semantics.
 * Optional [checked], [selected], [stateDescription], and [semanticsRole] expose toggle,
 * selection, or disclosure state to assistive technologies (WCAG 2.2 SC 4.1.2).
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
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    checked: Boolean? = null,
    selected: Boolean? = null,
    stateDescription: String? = null,
    semanticsRole: Role? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val stateSemantics = buildThemedButtonStateSemantics(
        checked = checked,
        selected = selected,
        stateDescription = stateDescription,
        semanticsRole = semanticsRole,
    )
    val look = LocalLinkpointLook.current
    val resolvedContentPadding = contentPadding ?: when (variant) {
        ThemedButtonVariant.TEXT -> look.densityTokens.textButtonContentPadding

        ThemedButtonVariant.PRIMARY,
        ThemedButtonVariant.TONAL,
        ThemedButtonVariant.OUTLINED,
        -> look.densityTokens.buttonContentPadding
    }
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val frostedMode = rememberFrostedControlSurfaceMode(look = look, glassEnabled = glassEnabled)
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedShape = shape ?: look.buttonShape
    val isRetroBevel = look.retroControlBevel.enabled
    val applyRetroBevel = isRetroBevel && variant != ThemedButtonVariant.TEXT
    val isBevelButton = look.surfaceTreatment == SurfaceTreatment.BEVEL && variant != ThemedButtonVariant.TEXT
    val stateTokens = rememberThemedControlStateTokens(look = look, colorScheme = cs)
    val containerContrastColor = LocalThemedContainerContrastColor.current
    val containerBackgroundColor = LocalThemedContainerBackgroundColor.current
    val adaptedPrimaryColors = if (
        colors == null &&
        variant == ThemedButtonVariant.PRIMARY &&
        containerContrastColor != null
    ) {
        resolveThemedContainerPrimaryButtonColors(
            containerContrastColor = containerContrastColor,
            containerBackgroundColor = containerBackgroundColor,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
    } else {
        null
    }
    val adaptedTonalColors = if (
        colors == null &&
        variant == ThemedButtonVariant.TONAL &&
        containerContrastColor != null
    ) {
        resolveThemedContainerTonalButtonColors(
            containerContrastColor = containerContrastColor,
            containerBackgroundColor = containerBackgroundColor,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
    } else {
        null
    }
    val resolvedColors = if (colors != null) {
        calibrateThemedButtonColors(
            colors = colors,
            variant = variant,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
    } else if (variant == ThemedButtonVariant.OUTLINED && containerContrastColor != null) {
        themedContainerOutlinedButtonColors(
            contentColor = containerContrastColor,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
            containerBackgroundColor = containerBackgroundColor,
        )
    } else if (variant == ThemedButtonVariant.TEXT && containerContrastColor != null) {
        val (textContent, textDisabledContent) = resolveThemedContainerTextButtonColors(
            containerContrastColor = containerContrastColor,
            containerBackgroundColor = containerBackgroundColor,
            stateTokens = stateTokens,
        )
        ButtonDefaults.textButtonColors(
            containerColor = Color.Transparent,
            contentColor = textContent,
            disabledContainerColor = stateTokens.buttonTextDisabledContainerColor,
            disabledContentColor = textDisabledContent,
        )
    } else if (adaptedPrimaryColors != null) {
        ButtonDefaults.buttonColors(
            containerColor = adaptedPrimaryColors.first,
            contentColor = adaptedPrimaryColors.second,
            disabledContainerColor = stateTokens.buttonPrimaryDisabledContainerColor,
            disabledContentColor = stateTokens.buttonPrimaryDisabledContentColor,
        )
    } else if (adaptedTonalColors != null) {
        ButtonDefaults.filledTonalButtonColors(
            containerColor = adaptedTonalColors.first,
            contentColor = adaptedTonalColors.second,
            disabledContainerColor = stateTokens.buttonTonalDisabledContainerColor,
            disabledContentColor = stateTokens.buttonTonalDisabledContentColor,
        )
    } else {
        resolveThemedButtonColors(variant, look, cs, stateTokens)
    }
    val applyAquaButtonGel = !applyRetroBevel &&
        enabled &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN &&
        (variant == ThemedButtonVariant.PRIMARY || variant == ThemedButtonVariant.TONAL) &&
        resolvedColors.containerColor.alpha > 0f
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isPressed = if (applyRetroBevel || isBevelButton || applyAquaButtonGel) {
        resolvedInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val highlightColor = ColorContrast.specularHighlightFor(cs, lp)
    val effectiveCallerBorder = if (
        variant == ThemedButtonVariant.OUTLINED &&
        border == null &&
        containerContrastColor != null
    ) {
        themedContainerOutlinedButtonBorder(
            borderColor = containerContrastColor,
            enabled = enabled,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
            containerBackgroundColor = containerBackgroundColor,
        )
    } else {
        border
    }
    val outlinedBorderPolicy = if (variant == ThemedButtonVariant.OUTLINED) {
        resolveThemedOutlinedButtonBorderPolicy(
            enabled = enabled,
            isRetroBevel = isRetroBevel,
            look = look,
            stateTokens = stateTokens,
            glassEnabled = frostedMode == FrostedControlSurfaceMode.STANDALONE_GLASS,
            callerBorder = effectiveCallerBorder,
        )
    } else {
        null
    }
    val aquaGelStyle = if (applyAquaButtonGel) {
        resolveMacAquaButtonGelStyle(
            containerColor = resolvedColors.containerColor,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled),
            foreground = resolvedColors.contentColor,
            alternateForeground = cs.onSurface,
            pressed = isPressed,
            cornerRadius = resolveMacAquaControlCornerRadius(
                shape = shape,
                defaultShape = look.buttonShape,
                fallbackCornerRadius = layout.cornerSmall,
            ),
        )
    } else {
        null
    }
    val applySkeuomorphBevel = !applyRetroBevel && isBevelButton
    val applySurfaceTreatment = !applyRetroBevel && variant != ThemedButtonVariant.TEXT && enabled
    val nestedFrostedOutlined = !applyRetroBevel &&
        variant == ThemedButtonVariant.OUTLINED &&
        frostedMode == FrostedControlSurfaceMode.NESTED_INSET
    val frostedOutlinedSurface = if (
        applySurfaceTreatment &&
        frostedMode == FrostedControlSurfaceMode.STANDALONE_GLASS &&
        variant == ThemedButtonVariant.OUTLINED
    ) {
        resolveFrostedControlSurface(
            baseContainer = cs.surfaceContainerHigh,
            alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
            refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
            rawBorderColor = outlinedBorderPolicy?.frostedRimBorderColor ?: look.outlinedButtonBorder,
            look = look,
            highlight = lp.specularHighlight,
            isLight = lp.isLight,
        )
    } else {
        null
    }
    val treatmentModifier = when {
        applySkeuomorphBevel -> Modifier.skeuomorphRoundedBevelForShape(
            shape = resolvedShape,
            fallbackCornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
            raised = resolveThemedButtonSkeuomorphBevelRaised(
                checked = checked,
                selected = selected,
                isPressed = isPressed,
            ),
            drawRim = border == null && variant != ThemedButtonVariant.OUTLINED,
            omitBottomEdgeWhenFlat = false,
            enabled = enabled,
        )

        !applySurfaceTreatment -> Modifier

        else -> when (look.surfaceTreatment) {
            SurfaceTreatment.GLOSS -> {
                val glossBase = when {
                    resolvedColors.containerColor.alpha > 0f -> resolvedColors.containerColor
                    variant == ThemedButtonVariant.PRIMARY -> look.primaryButtonContainer
                    variant == ThemedButtonVariant.TONAL -> look.tonalButtonContainer
                    else -> cs.surfaceContainerHigh
                }
                val glossStyle = resolveThemedButtonGlossStyle(
                    glossBase = glossBase,
                    colorScheme = cs,
                    extra = lp,
                    glassEnabled = glassEnabled,
                )
                Modifier
                    .clip(resolvedShape)
                    .drawWithContent {
                        drawContent()
                        val sheenHeight = size.height * 0.48f
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to glossStyle.highlightColor.copy(alpha = glossStyle.sheenPeak),
                                    0.85f to glossStyle.highlightColor.copy(alpha = glossStyle.sheenFloor),
                                    1.0f to Color.Transparent,
                                ),
                                startY = 0f,
                                endY = sheenHeight,
                            ),
                            topLeft = Offset.Zero,
                            size = Size(size.width, sheenHeight),
                        )
                        val edgePx = 1.dp.toPx()
                        drawRect(
                            color = glossStyle.highlightColor.copy(alpha = glossStyle.topEdgeAlpha),
                            topLeft = Offset.Zero,
                            size = Size(size.width, edgePx),
                        )
                    }
            }

            SurfaceTreatment.FROSTED -> if (frostedOutlinedSurface != null) {
                val buttonCornerRadii = resolveThemedSurfaceCornerRadii(resolvedShape)
                val buttonCornerRadius = buttonCornerRadii?.let { maxOf(it.topStart, it.topEnd) }
                    ?: resolveThemedSurfaceUniformCornerRadius(resolvedShape)
                    ?: layout.cornerSmall.coerceAtLeast(10.dp)
                val buttonBottomCornerRadius = buttonCornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
                    ?: buttonCornerRadius
                Modifier
                    .clip(resolvedShape)
                    .liquidGlassSurface(
                        tint = frostedOutlinedSurface.effectiveTint,
                        accent = cs.primary,
                        highlight = lp.specularHighlight,
                        cornerRadius = buttonCornerRadius,
                        isLight = frostedOutlinedSurface.isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
                        glassEnabled = true,
                        borderColor = frostedOutlinedSurface.rimBorderColor,
                        bottomCornerRadius = buttonBottomCornerRadius,
                        rimWidth = outlinedBorderPolicy?.frostedRimBorderWidth ?: look.controlBorderWidth,
                        cornerRadii = buttonCornerRadii,
                    )
            } else if (glassEnabled && variant != ThemedButtonVariant.OUTLINED) {
                Modifier
                    .clip(resolvedShape)
                    .drawWithContent {
                        drawContent()
                        val edgePx = 1.dp.toPx()
                        drawRect(
                            color = highlightColor.copy(alpha = 0.22f),
                            topLeft = Offset.Zero,
                            size = Size(size.width, edgePx),
                        )
                    }
            } else {
                Modifier
            }

            SurfaceTreatment.AQUA_PORCELAIN -> if (aquaGelStyle != null) {
                Modifier
                    .clip(resolvedShape)
                    .macAquaGel(
                        base = aquaGelStyle.base,
                        highlight = aquaGelStyle.highlight,
                        cornerRadius = aquaGelStyle.cornerRadius,
                    )
            } else {
                Modifier
            }

            SurfaceTreatment.BEVEL,
            SurfaceTreatment.STANDARD,
            -> Modifier
        }
    }
    val retroBevelContainerColor = if (applyRetroBevel) {
        if (enabled) resolvedColors.containerColor else resolvedColors.disabledContainerColor
    } else {
        Color.Transparent
    }
    val sizedModifier = modifier
        .then(if (stateSemantics != null) Modifier.semantics(properties = stateSemantics) else Modifier)
        .minimumInteractiveComponentSize()
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = resolvedShape,
            pointerIcon = PointerIcon.Hand,
            stateTokens = stateTokens,
            drawBorder = !applyRetroBevel && !isBevelButton,
        )
        .linkpointFocusRingIndicator(resolvedInteractionSource)
        .then(
            if (applyRetroBevel) {
                Modifier
                    .clip(resolvedShape)
                    .then(
                        if (retroBevelContainerColor != Color.Transparent) {
                            Modifier.background(retroBevelContainerColor, resolvedShape)
                        } else {
                            Modifier
                        },
                    )
                    .bevel3DFrame(
                        sunken = isPressed,
                        doubleBevel = look.retroControlBevel.doubleBevel,
                        strokeWidth = look.retroControlBevel.thickness,
                    )
            } else {
                treatmentModifier
            },
        )
    val wrappedOnClick = {
        if (playInteractionSound) {
            performUiAudio(UiInteractionSound.BUTTON_TAP)
        }
        onClick()
    }

    val effectiveColors = when {
        applyRetroBevel -> resolvedColors.copy(
            containerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
        )

        frostedOutlinedSurface != null -> resolvedColors.copy(
            contentColor = frostedOutlinedSurface.calibrateForeground(resolvedColors.contentColor),
        )

        nestedFrostedOutlined -> {
            val insetFill = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = lp.isLight)
            resolvedColors.copy(
                containerColor = insetFill,
                contentColor = calibrateNestedFrostedForeground(
                    rawForeground = resolvedColors.contentColor,
                    look = look,
                    colorScheme = cs,
                    isLight = lp.isLight,
                    insetColor = insetFill,
                ),
                disabledContainerColor = insetFill.copy(alpha = insetFill.alpha * 0.6f),
            )
        }

        aquaGelStyle != null -> resolvedColors.copy(
            containerColor = Color.Transparent,
            contentColor = aquaGelStyle.contentColor ?: resolvedColors.contentColor,
        )

        else -> resolvedColors
    }

    val effectiveFilledBorder = if (applyRetroBevel && border?.brush is SolidColor) {
        null
    } else {
        border ?: resolveThemedFilledButtonBorder(
            enabled = enabled,
            isRetroBevel = isRetroBevel,
            look = look,
            stateTokens = stateTokens,
        )
    }

    CompositionLocalProvider(LocalFocusRingShape provides resolvedShape) {
        when (variant) {
            // ui-audio-primitive: ThemedButton PRIMARY variant wraps Material3 Button with UI audio
            ThemedButtonVariant.PRIMARY -> Button(
                onClick = wrappedOnClick,
                modifier = sizedModifier,
                enabled = enabled,
                shape = resolvedShape,
                colors = effectiveColors,
                border = effectiveFilledBorder,
                contentPadding = resolvedContentPadding,
                interactionSource = resolvedInteractionSource,
                content = content,
            )

            // ui-audio-primitive: ThemedButton TONAL variant wraps Material3 FilledTonalButton with UI audio
            ThemedButtonVariant.TONAL -> FilledTonalButton(
                onClick = wrappedOnClick,
                modifier = sizedModifier,
                enabled = enabled,
                shape = resolvedShape,
                colors = effectiveColors,
                border = effectiveFilledBorder,
                contentPadding = resolvedContentPadding,
                interactionSource = resolvedInteractionSource,
                content = content,
            )

            // ui-audio-primitive: ThemedButton OUTLINED variant wraps Material3 OutlinedButton with UI audio
            ThemedButtonVariant.OUTLINED -> OutlinedButton(
                onClick = wrappedOnClick,
                modifier = sizedModifier,
                enabled = enabled,
                shape = resolvedShape,
                colors = effectiveColors,
                border = if (nestedFrostedOutlined && effectiveCallerBorder == null && enabled) {
                    resolveFrostedInsetBorder(look = look, colorScheme = cs)
                } else {
                    outlinedBorderPolicy?.buttonBorder
                },
                contentPadding = resolvedContentPadding,
                interactionSource = resolvedInteractionSource,
                content = content,
            )

            // ui-audio-primitive: ThemedButton TEXT variant wraps Material3 TextButton with UI audio
            ThemedButtonVariant.TEXT -> TextButton(
                onClick = wrappedOnClick,
                modifier = sizedModifier,
                enabled = enabled,
                shape = resolvedShape,
                colors = effectiveColors,
                border = border,
                contentPadding = resolvedContentPadding,
                interactionSource = resolvedInteractionSource,
                content = content,
            )
        }
    }
}

internal fun resolveThemedButtonSkeuomorphBevelRaised(
    checked: Boolean?,
    selected: Boolean?,
    isPressed: Boolean,
): Boolean = !(checked == true || selected == true) && !isPressed

internal fun Modifier.applyThemedControlBorder(
    width: Dp,
    color: Color,
    shape: Shape,
): Modifier = border(width, color, shape)

internal fun Modifier.applyThemedControlBorder(
    border: BorderStroke,
    shape: Shape,
): Modifier = border(border = border, shape = shape)

fun resolveThemedContainerOutlinedButtonBorder(
    borderColor: Color,
    enabled: Boolean = true,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    containerBackgroundColor: Color? = null,
): BorderStroke? = if (isRetroBevel) {
    null
} else {
    val hostBg = containerBackgroundColor?.takeIf {
        it != Color.Transparent && it != Color.Unspecified && it.alpha >= 1f
    }?.copy(alpha = 1f)
    val resolvedColor = if (enabled) {
        borderColor
    } else if (hostBg != null) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(borderColor.copy(alpha = 1f), hostBg, 0.32f),
            bg = hostBg,
            minRatio = ColorContrast.chromeFloor(stateTokens.highContrast),
        )
    } else {
        stateTokens.buttonOutlinedDisabledBorderColor
    }
    BorderStroke(
        width = look.controlBorderWidth,
        color = resolvedColor,
    )
}

@Composable
fun themedContainerOutlinedButtonBorder(
    borderColor: Color,
    enabled: Boolean = true,
    look: ResolvedLook = LocalLinkpointLook.current,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
    ),
    containerBackgroundColor: Color? = LocalThemedContainerBackgroundColor.current,
): BorderStroke? = resolveThemedContainerOutlinedButtonBorder(
    borderColor = borderColor,
    enabled = enabled,
    isRetroBevel = look.navChrome == NavChrome.WIN95_CLASSIC || look.navChrome == NavChrome.WINAMP_CLASSIC,
    look = look,
    stateTokens = stateTokens,
    containerBackgroundColor = containerBackgroundColor,
)

/**
 * Focus-ring-aware wrapper around Material 3 [IconButton] and [IconToggleButton].
 *
 * Material 3 [IconButton] manages its own ripple indication internally and ignores
 * `LocalIndication`. This wrapper wires a shared [MutableInteractionSource] into both the
 * underlying button and [Modifier.linkpointFocusRingIndicator] using
 * [LocalLinkpointLook.current.buttonShape] while enforcing a >= 48.dp touch target
 * (WCAG 2.2 SC 2.4.7, 1.4.11, 2.4.13, 2.5.8).
 *
 * When [checked] is non-null, delegates to Material 3 [IconToggleButton] so Android Accessibility
 * exposes `ToggleableState` (WCAG 2.2 SC 4.1.2). When [activeContainer] is true, renders a tonal
 * container fill and 1.dp outline border so active state does not rely on icon tint color alone
 * (WCAG 2.2 SC 1.4.1).
 */
@Composable
fun ThemedIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    sound: UiInteractionSound = UiInteractionSound.BUTTON_TAP,
    checked: Boolean? = null,
    stateDescription: String? = null,
    activeContainer: Boolean = checked == true,
    minSize: Dp = 48.dp,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val stateTokens = rememberThemedControlStateTokens(look = look, colorScheme = cs)
    val defaultColors = resolveThemedIconButtonColors(look, cs, stateTokens)
    val baseColors = if (colors != null) {
        calibrateThemedIconButtonColors(
            colors = colors,
            isFilledTonal = false,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
    } else {
        defaultColors
    }
    val containerStyle = resolveThemedIconButtonContainerStyle(
        look = look,
        enabled = enabled,
        activeContainer = activeContainer,
        baseColors = baseColors,
        defaultColors = defaultColors,
        hasCustomColors = colors != null,
        secondaryContainer = cs.secondaryContainer,
        onSecondaryContainer = cs.onSecondaryContainer,
        primary = cs.primary,
        stateTokens = stateTokens,
    )
    val resolvedDisabledContentColor = if (activeContainer && baseColors.containerColor == Color.Transparent && colors == null) {
        stateTokens.filledTonalIconButtonDisabledContentColor
    } else {
        baseColors.disabledContentColor
    }
    val buttonShape = containerStyle.shape
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val iconBorderWidth = if (highContrast) {
        look.controlBorderWidth.coerceAtLeast(2.dp)
    } else {
        look.controlBorderWidth
    }
    val surface = rememberThemedIconButtonSurface(
        look = look,
        colorScheme = cs,
        colors = IconButtonColors(
            containerColor = containerStyle.containerColor,
            contentColor = containerStyle.contentColor,
            disabledContainerColor = containerStyle.containerColor,
            disabledContentColor = resolvedDisabledContentColor,
        ),
        shape = buttonShape,
        enabled = enabled,
        active = checked == true || activeContainer,
        interactionSource = resolvedInteractionSource,
        borderColor = containerStyle.borderColor,
        borderWidth = iconBorderWidth,
        frostedBorderColor = containerStyle.borderColor ?: Color.Unspecified,
        drawBevelRim = containerStyle.borderColor == null,
        drawStandardBackgroundInModifier = true,
    )
    val resolvedContentColor = surface.effectiveColors.contentColor
    val baseModifier = modifier
        .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
        .then(
            if (stateDescription != null) {
                Modifier.semantics { this.stateDescription = stateDescription }
            } else {
                Modifier
            },
        )
        .defaultMinSize(minWidth = minSize, minHeight = minSize)
        .minimumInteractiveComponentSize()
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = buttonShape,
            pointerIcon = PointerIcon.Hand,
            stateTokens = stateTokens,
            drawBorder = !isRetroBevel && !isSkeuomorphBevel,
        )
    val materialIconButtonModifier = baseModifier
        .linkpointFocusRingIndicator(resolvedInteractionSource, shape = buttonShape)
        .then(surface.modifier)

    CompositionLocalProvider(LocalFocusRingShape provides buttonShape) {
        if (checked != null) {
            // ui-audio-primitive: ThemedIconToggleButton wraps Material3 IconToggleButton with toggle UI audio
            IconToggleButton(
                checked = checked,
                onCheckedChange = {
                    if (playInteractionSound) {
                        performUiAudio(sound)
                    }
                    onClick()
                },
                modifier = materialIconButtonModifier,
                enabled = enabled,
                colors = IconButtonDefaults.iconToggleButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = resolvedContentColor,
                    disabledContainerColor = Color.Transparent,
                    disabledContentColor = resolvedDisabledContentColor,
                    checkedContainerColor = Color.Transparent,
                    checkedContentColor = resolvedContentColor,
                ),
                interactionSource = resolvedInteractionSource,
                content = content,
            )
        } else if (minSize < 40.dp) {
            val contentColor = if (enabled) resolvedContentColor else resolvedDisabledContentColor
            Box(
                modifier = baseModifier
                    .then(surface.modifier)
                    .clip(buttonShape)
                    // ui-audio-primitive: ThemedIconButton custom skin path wraps clickable with UI audio
                    .clickable(
                        interactionSource = resolvedInteractionSource,
                        indication = LocalIndication.current,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = {
                            if (playInteractionSound) {
                                performUiAudio(sound)
                            }
                            onClick()
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides contentColor, content = content)
            }
        } else {
            // ui-audio-primitive: ThemedIconButton wraps Material3 IconButton with UI audio
            IconButton(
                onClick = {
                    if (playInteractionSound) {
                        performUiAudio(sound)
                    }
                    onClick()
                },
                modifier = materialIconButtonModifier,
                enabled = enabled,
                colors = baseColors.copy(
                    containerColor = Color.Transparent,
                    contentColor = resolvedContentColor,
                    disabledContainerColor = Color.Transparent,
                    disabledContentColor = resolvedDisabledContentColor,
                ),
                interactionSource = resolvedInteractionSource,
                content = content,
            )
        }
    }
}

/**
 * Focus-ring-aware wrapper around Material 3 [FilledTonalIconButton].
 *
 * Wires a shared [MutableInteractionSource] into both [FilledTonalIconButton] and
 * [Modifier.linkpointFocusRingIndicator] with [shape] (defaulting to
 * [LocalLinkpointLook.current.buttonShape]) while enforcing a >= 48.dp touch target
 * (WCAG 2.2 SC 2.4.7, 1.4.11, 2.4.13, 2.5.8).
 */
@Composable
fun ThemedFilledTonalIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = LocalLinkpointLook.current.buttonShape,
    colors: IconButtonColors? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    active: Boolean = false,
    drawBevelRim: Boolean = true,
    frostedBorderColor: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val stateTokens = rememberThemedControlStateTokens(look = look, colorScheme = cs)
    val resolvedColors = if (colors != null) {
        calibrateThemedIconButtonColors(
            colors = colors,
            isFilledTonal = true,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
    } else {
        resolveThemedFilledTonalIconButtonColors(look, cs, stateTokens)
    }
    val surface = rememberThemedIconButtonSurface(
        look = look,
        colorScheme = cs,
        colors = resolvedColors,
        shape = shape,
        enabled = enabled,
        active = active,
        interactionSource = resolvedInteractionSource,
        borderColor = null,
        borderWidth = look.controlBorderWidth,
        frostedBorderColor = frostedBorderColor,
        drawBevelRim = drawBevelRim,
        drawStandardBackgroundInModifier = false,
    )
    val sizedModifier = modifier
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .minimumInteractiveComponentSize()
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = shape,
            pointerIcon = PointerIcon.Hand,
            stateTokens = stateTokens,
            drawBorder = !isRetroBevel && !isSkeuomorphBevel,
        )
        .linkpointFocusRingIndicator(resolvedInteractionSource, shape = shape)
        .then(surface.modifier)

    CompositionLocalProvider(LocalFocusRingShape provides shape) {
        // ui-audio-primitive: ThemedFilledTonalIconButton wraps Material3 FilledTonalIconButton with UI audio
        FilledTonalIconButton(
            onClick = {
                if (playInteractionSound) {
                    performUiAudio(UiInteractionSound.BUTTON_TAP)
                }
                onClick()
            },
            modifier = sizedModifier,
            enabled = enabled,
            shape = shape,
            colors = surface.effectiveColors,
            interactionSource = resolvedInteractionSource,
            content = content,
        )
    }
}

@Composable
private fun DispatchThemedLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier,
    color: Color,
    trackColor: Color,
) {
    val look = LocalLinkpointLook.current
    when (look.controlProfile.progressStyle) {
        SkinProgressStyle.RETRO_BEVEL -> SkinRetroLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.MAC_AQUA_GEL -> SkinMacAquaLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.SKEUOMORPH_GROOVE -> SkinSkeuomorphLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.SEGMENTED_BLOCKS -> SkinSegmentedBlocksLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.SEGMENTED_PILLS -> SkinSegmentedPillsLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.CHAMFERED_HUD -> SkinChamferedHudLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.STARGATE_CHEVRONS -> SkinStargateChevronsLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.HAIRLINE_RULE -> SkinHairlineRuleLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.SHARP_BLOCK -> SkinSharpBlockLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.GLASS_SPECULAR -> SkinGlassSpecularLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )

        SkinProgressStyle.SOFT_ROUNDED -> SkinSoftRoundedLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )
    }
}

@Composable
private fun DispatchThemedCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier,
    color: Color,
    trackColor: Color,
    strokeWidth: Dp,
    contentDescription: String? = null,
    liveRegionMode: LiveRegionMode? = null,
) {
    val look = LocalLinkpointLook.current
    val resolvedModifier = if (contentDescription != null || liveRegionMode != null) {
        modifier.semantics {
            if (contentDescription != null) {
                this.contentDescription = contentDescription
            }
            if (liveRegionMode != null) {
                this.liveRegion = liveRegionMode
            }
        }
    } else {
        modifier
    }
    when (look.controlProfile.progressStyle) {
        SkinProgressStyle.RETRO_BEVEL -> SkinRetroCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.MAC_AQUA_GEL -> SkinMacAquaCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SKEUOMORPH_GROOVE -> SkinSkeuomorphCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SEGMENTED_BLOCKS -> SkinSegmentedBlocksCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SEGMENTED_PILLS -> SkinSegmentedPillsCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.CHAMFERED_HUD -> SkinChamferedHudCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.STARGATE_CHEVRONS -> SkinStargateChevronsCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.HAIRLINE_RULE -> SkinHairlineRuleCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SHARP_BLOCK -> SkinSharpBlockCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.GLASS_SPECULAR -> SkinGlassSpecularCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SOFT_ROUNDED -> SkinSoftRoundedCircularProgressIndicator(
            progress = progress,
            modifier = resolvedModifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )
    }
}

/**
 * Theme-adapted determinate linear progress indicator.
 *
 * Exhaustively dispatches to the active layout pack's skin-native linear renderer via
 * [SkinControlProfile.progressStyle].
 */
@Composable
fun ThemedLinearProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    DispatchThemedLinearProgressIndicator(
        progress = progress,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
    )
}

/**
 * Theme-adapted indeterminate linear progress indicator.
 *
 * Exhaustively dispatches to the active layout pack's skin-native linear renderer via
 * [SkinControlProfile.progressStyle].
 */
@Composable
fun ThemedLinearProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    DispatchThemedLinearProgressIndicator(
        progress = null,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
    )
}

/**
 * Theme-adapted indeterminate circular progress indicator for compact loading states.
 *
 * Exhaustively dispatches to the active layout pack's skin-native circular renderer via
 * [SkinControlProfile.progressStyle]. Standalone indicators default to a localized loading
 * [contentDescription] and [LiveRegionMode.Polite]; pass `contentDescription = null` when nested
 * inside a labeled button or status wrapper so TalkBack does not announce duplicate labels.
 */
@Composable
fun ThemedCircularProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
    contentDescription: String? = stringResource(UiComponentsR.string.shell_crystal_loader_content_description),
    liveRegionMode: LiveRegionMode? = if (contentDescription != null) LiveRegionMode.Polite else null,
) {
    DispatchThemedCircularProgressIndicator(
        progress = null,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        strokeWidth = strokeWidth,
        contentDescription = contentDescription,
        liveRegionMode = liveRegionMode,
    )
}

/**
 * Theme-adapted determinate circular progress indicator.
 *
 * Exhaustively dispatches to the active layout pack's skin-native circular renderer via
 * [SkinControlProfile.progressStyle].
 */
@Composable
fun ThemedCircularProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
    contentDescription: String? = null,
    liveRegionMode: LiveRegionMode? = null,
) {
    DispatchThemedCircularProgressIndicator(
        progress = progress,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        strokeWidth = strokeWidth,
        contentDescription = contentDescription,
        liveRegionMode = liveRegionMode,
    )
}

/**
 * Audio-wired wrapper around Material 3 [NavigationBarItem].
 *
 * Emits [sound] (defaulting to [UiInteractionSound.TAB_SWITCH]) when [playInteractionSound] is
 * `true` (suppressing re-selection when [suppressWhenSelected] is `true`). Pass
 * `playInteractionSound = false` when destination-change audio is dispatched centrally by the
 * shell router (for example `Root.kt`) to prevent double playback.
 */
@Composable
fun RowScope.ThemedNavigationBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: (@Composable () -> Unit)? = null,
    alwaysShowLabel: Boolean = true,
    colors: NavigationBarItemColors = NavigationBarItemDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    sound: UiInteractionSound = UiInteractionSound.TAB_SWITCH,
    suppressWhenSelected: Boolean = true,
) {
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val navShape = LocalLinkpointLook.current.navIndicatorShape
    // ui-audio-primitive: ThemedNavigationBarItem wraps Material3 NavigationBarItem with nav UI audio
    NavigationBarItem(
        selected = selected,
        onClick = {
            if (playInteractionSound && (!suppressWhenSelected || !selected)) {
                performUiAudio(sound)
            }
            onClick()
        },
        icon = icon,
        modifier = modifier
            .themedInteractiveState(interactionSource = resolvedInteractionSource, enabled = enabled, shape = navShape)
            .linkpointFocusRingIndicator(resolvedInteractionSource, shape = navShape),
        enabled = enabled,
        label = label,
        alwaysShowLabel = alwaysShowLabel,
        colors = colors,
        interactionSource = resolvedInteractionSource,
    )
}

/**
 * Audio-wired wrapper around Material 3 [NavigationRailItem].
 *
 * Emits [sound] (defaulting to [UiInteractionSound.TAB_SWITCH]) when [playInteractionSound] is
 * `true` (suppressing re-selection when [suppressWhenSelected] is `true`). Pass
 * `playInteractionSound = false` when destination-change audio is dispatched centrally by the
 * shell router (for example `Root.kt`) to prevent double playback.
 */
@Composable
fun ThemedNavigationRailItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: (@Composable () -> Unit)? = null,
    alwaysShowLabel: Boolean = true,
    colors: NavigationRailItemColors = NavigationRailItemDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    sound: UiInteractionSound = UiInteractionSound.TAB_SWITCH,
    suppressWhenSelected: Boolean = true,
) {
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val navShape = LocalLinkpointLook.current.navIndicatorShape
    // ui-audio-primitive: ThemedNavigationRailItem wraps Material3 NavigationRailItem with nav UI audio
    NavigationRailItem(
        selected = selected,
        onClick = {
            if (playInteractionSound && (!suppressWhenSelected || !selected)) {
                performUiAudio(sound)
            }
            onClick()
        },
        icon = icon,
        modifier = modifier
            .themedInteractiveState(interactionSource = resolvedInteractionSource, enabled = enabled, shape = navShape)
            .linkpointFocusRingIndicator(resolvedInteractionSource, shape = navShape),
        enabled = enabled,
        label = label,
        alwaysShowLabel = alwaysShowLabel,
        colors = colors,
        interactionSource = resolvedInteractionSource,
    )
}
