package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ChipColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuBoxScope
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemColors
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.LocalSoftKeyRegistry
import app.linkpoint.viewer.ui.RegisterSoftKeys
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.SoftKeyHost
import app.linkpoint.viewer.ui.dispatchComposeKeyEvent
import app.linkpoint.viewer.ui.rememberWindowWidthDp
import java.util.Locale
import androidx.compose.material3.CircularProgressIndicator as MaterialCircularProgressIndicator

/**
 * Propagates the paired semantic `on*Container` contrast color from a colored [ThemedSurface]
 * (`primaryContainer`, `secondaryContainer`, `tertiaryContainer`, or `errorContainer`) to
 * descendant [ThemedButton] controls with [ThemedButtonVariant.OUTLINED]. Standard surfaces reset
 * this local to `null` so nested cards restore default surface calibration.
 */
internal val LocalThemedContainerContrastColor = compositionLocalOf<Color?> { null }

internal fun resolveThemedContainerContrastColor(
    containerColor: Color,
    colorScheme: ColorScheme,
): Color? = when (containerColor) {
    colorScheme.primaryContainer -> colorScheme.onPrimaryContainer
    colorScheme.secondaryContainer -> colorScheme.onSecondaryContainer
    colorScheme.tertiaryContainer -> colorScheme.onTertiaryContainer
    colorScheme.errorContainer -> colorScheme.onErrorContainer
    else -> null
}

/** Semantic visual emphasis variants for [ThemedButton]. */
enum class ThemedButtonVariant {
    PRIMARY,
    TONAL,
    OUTLINED,
    TEXT,
}

internal fun buildThemedButtonStateSemantics(
    checked: Boolean? = null,
    selected: Boolean? = null,
    stateDescription: String? = null,
    semanticsRole: Role? = null,
): (SemanticsPropertyReceiver.() -> Unit)? {
    require(checked == null || selected == null) {
        "ThemedButton cannot specify both checked and selected state semantics."
    }
    if (checked == null && selected == null && stateDescription == null && semanticsRole == null) {
        return null
    }
    return {
        if (checked != null) {
            toggleableState = ToggleableState(checked)
        }
        if (selected != null) {
            this.selected = selected
        }
        if (semanticsRole != null) {
            role = semanticsRole
        }
        if (stateDescription != null) {
            this.stateDescription = stateDescription
        }
    }
}

@Immutable
internal data class MacAquaButtonGelStyle(
    val base: Color,
    val highlight: Color,
    val contentColor: Color?,
    val specularPeakSurface: Color,
    val cornerRadius: Dp,
)

/**
 * Resolves the Mac OS X Aqua liquid-gel capsule styling for an enabled filled [ThemedButton],
 * [ThemedChip], [ThemedTab], or [ThemedFilledTonalIconButton], forwarding [foreground] and
 * [alternateForeground] to [resolveMacAquaGelStyle] for luminance-safe specular highlight
 * attenuation, light-container grounding (`relativeLuminance >= 0.45`), and pressed deepening.
 */
internal fun resolveMacAquaButtonGelStyle(
    containerColor: Color,
    primary: Color,
    scrim: Color,
    specularHighlight: Color,
    foreground: Color? = null,
    alternateForeground: Color? = null,
    minContrastRatio: Double = ColorContrast.WCAG_AA_TEXT,
    pressed: Boolean = false,
    cornerRadius: Dp = 999.dp,
): MacAquaButtonGelStyle {
    val resolved = resolveMacAquaGelStyle(
        containerColor = containerColor,
        primary = primary,
        scrim = scrim,
        specularHighlight = specularHighlight,
        foreground = foreground,
        alternateForeground = alternateForeground,
        minContrastRatio = minContrastRatio,
        pressed = pressed,
        cornerRadius = cornerRadius,
    )
    return MacAquaButtonGelStyle(
        base = resolved.base,
        highlight = resolved.highlight,
        contentColor = resolved.contentColor,
        specularPeakSurface = resolved.specularPeakSurface,
        cornerRadius = resolved.cornerRadius,
    )
}

/**
 * Resolves the corner radius for Mac OS X Aqua gel and porcelain interactive controls.
 *
 * Returns `999.dp` for default capsule shapes (`shape == null` or `shape == defaultShape`),
 * extracts the exact uniform radius for custom symmetric shapes (including `0.dp` for
 * [RectangleShape] and `999.dp` for [CircleShape]), and falls back to [fallbackCornerRadius]
 * for asymmetric or arbitrary custom shapes.
 */
internal fun resolveMacAquaControlCornerRadius(
    shape: Shape?,
    defaultShape: Shape,
    fallbackCornerRadius: Dp,
): Dp {
    if (shape == null || shape == defaultShape) return 999.dp
    return resolveThemedSurfaceUniformCornerRadius(shape) ?: fallbackCornerRadius
}

internal fun shouldSuppressThemedFilterChipBorder(
    isRetroBevel: Boolean,
    useFrostedGlass: Boolean,
    useAeroGloss: Boolean,
    useAquaSelectedGel: Boolean,
): Boolean = isRetroBevel || useFrostedGlass || useAeroGloss || useAquaSelectedGel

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
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedShape = shape ?: look.buttonShape
    val isRetroBevel = look.retroControlBevel.enabled
    val applyRetroBevel = isRetroBevel && variant != ThemedButtonVariant.TEXT
    val isBevelButton = look.surfaceTreatment == SurfaceTreatment.BEVEL && variant != ThemedButtonVariant.TEXT
    val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = LocalHighContrastEnabled.current)
    val containerContrastColor = LocalThemedContainerContrastColor.current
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
            glassEnabled = glassEnabled,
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
    val applySurfaceTreatment = !applyRetroBevel && variant != ThemedButtonVariant.TEXT && enabled
    val frostedOutlinedSurface = if (
        applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled &&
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
    val treatmentModifier = if (!applySurfaceTreatment) {
        Modifier
    } else {
        when (look.surfaceTreatment) {
            SurfaceTreatment.BEVEL ->
                Modifier
                    .clip(resolvedShape)
                    .roundedTactileBevel(
                        cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                        raised = !isPressed,
                        drawRim = border == null && variant != ThemedButtonVariant.OUTLINED,
                    )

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
            } else if (glassEnabled) {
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

            SurfaceTreatment.STANDARD -> Modifier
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
                border = outlinedBorderPolicy?.buttonBorder,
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

@Composable
internal fun themedContainerOutlinedButtonColors(
    contentColor: Color,
    look: ResolvedLook = LocalLinkpointLook.current,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): ButtonColors = ButtonDefaults.outlinedButtonColors(
    containerColor = Color.Transparent,
    contentColor = contentColor,
    disabledContainerColor = stateTokens.buttonOutlinedDisabledContainerColor,
    disabledContentColor = stateTokens.buttonOutlinedDisabledContentColor,
)

internal fun resolveThemedContainerOutlinedButtonBorder(
    borderColor: Color,
    enabled: Boolean = true,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
): BorderStroke? = if (isRetroBevel) {
    null
} else {
    BorderStroke(
        width = look.controlBorderWidth,
        color = if (enabled) {
            borderColor
        } else {
            stateTokens.buttonOutlinedDisabledBorderColor
        },
    )
}

@Composable
internal fun themedContainerOutlinedButtonBorder(
    borderColor: Color,
    enabled: Boolean = true,
    look: ResolvedLook = LocalLinkpointLook.current,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): BorderStroke? = resolveThemedContainerOutlinedButtonBorder(
    borderColor = borderColor,
    enabled = enabled,
    isRetroBevel = look.navChrome == NavChrome.WIN95_CLASSIC || look.navChrome == NavChrome.WINAMP_CLASSIC,
    look = look,
    stateTokens = stateTokens,
)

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

internal const val FROSTED_DISABLED_BORDER_MIN_CONTRAST: Double = 2.0
internal const val FROSTED_HIGH_CONTRAST_TEXT_FLOOR: Double = 7.0
internal const val FROSTED_HIGH_CONTRAST_CHROME_FLOOR: Double = 4.5

internal data class FrostedTextFieldCornerSpec(
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
    val cornerRadii: SurfaceCornerRadii?,
)

internal fun resolveFrostedTextFieldCornerSpec(
    shape: Shape,
    defaultCornerRadius: Dp,
): FrostedTextFieldCornerSpec {
    val cornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val cornerRadius = cornerRadii?.let { maxOf(it.topStart, it.topEnd) }
        ?: resolveThemedSurfaceUniformCornerRadius(shape)
        ?: defaultCornerRadius
    val bottomCornerRadius = cornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
        ?: cornerRadius
    return FrostedTextFieldCornerSpec(
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        cornerRadii = cornerRadii,
    )
}

internal fun resolveFrostedTextFieldBaseContainer(
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    enabled: Boolean,
    isError: Boolean,
): Color = when {
    !enabled -> stateTokens.disabledContainerColor
    isError -> stateTokens.errorContainerColor
    else -> look.inputContainer
}

internal fun resolveFrostedTextFieldCompositeEnvelope(
    baseSurface: Color,
    look: ResolvedLook,
    includeHostCardEnvelope: Boolean = true,
): List<Color> {
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val wellEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = baseSurface,
        alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
        highlight = look.specularHighlight,
        isLight = look.isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    if (!includeHostCardEnvelope) return wellEnvelope
    val cardEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = look.cardSurface,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = look.specularHighlight,
        isLight = look.isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    return wellEnvelope + cardEnvelope
}

internal data class FrostedTextFieldStateColors(
    val errorLabelColor: Color,
    val errorTextColor: Color,
    val errorPlaceholderColor: Color,
    val errorLeadingIconColor: Color,
    val errorTrailingIconColor: Color,
    val errorSupportingTextColor: Color,
    val disabledTextColor: Color,
    val disabledPlaceholderColor: Color,
    val disabledLabelColor: Color,
    val disabledLeadingIconColor: Color,
    val disabledTrailingIconColor: Color,
    val disabledSupportingTextColor: Color,
)

internal fun resolveFrostedTextFieldStateColors(
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    highContrast: Boolean = stateTokens.highContrast,
): FrostedTextFieldStateColors {
    val errorFloor = if (highContrast) FROSTED_HIGH_CONTRAST_TEXT_FLOOR else ColorContrast.WCAG_AA_TEXT
    val disabledContentFloor = if (highContrast) FROSTED_HIGH_CONTRAST_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
    val errorEnvelope = resolveFrostedTextFieldCompositeEnvelope(
        baseSurface = stateTokens.errorContainerColor,
        look = look,
        includeHostCardEnvelope = true,
    )
    val disabledEnvelope = resolveFrostedTextFieldCompositeEnvelope(
        baseSurface = stateTokens.disabledContainerColor,
        look = look,
        includeHostCardEnvelope = true,
    )
    return FrostedTextFieldStateColors(
        errorLabelColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorLabelColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorTextColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorPlaceholderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorPlaceholderColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorLeadingIconColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorLeadingIconColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorTrailingIconColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorTrailingIconColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        errorSupportingTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorSupportingTextColor,
            backgrounds = errorEnvelope,
            minRatio = errorFloor,
        ),
        disabledTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledTextColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledPlaceholderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledPlaceholderColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledLabelColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledLabelColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledLeadingIconColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledLeadingIconColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledTrailingIconColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledTrailingIconColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
        disabledSupportingTextColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledSupportingTextColor,
            backgrounds = disabledEnvelope,
            minRatio = disabledContentFloor,
        ),
    )
}

internal fun resolveFrostedTextFieldRimColor(
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    enabled: Boolean,
    isError: Boolean,
    isFocused: Boolean,
    highContrast: Boolean = stateTokens.highContrast,
): Color {
    val baseContainer = resolveFrostedTextFieldBaseContainer(
        look = look,
        stateTokens = stateTokens,
        enabled = enabled,
        isError = isError,
    )
    val inputEnvelope = resolveFrostedTextFieldCompositeEnvelope(
        baseSurface = baseContainer,
        look = look,
        includeHostCardEnvelope = true,
    )
    val chromeFloor = if (highContrast) FROSTED_HIGH_CONTRAST_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
    val disabledBorderFloor = if (highContrast) {
        FROSTED_HIGH_CONTRAST_CHROME_FLOOR
    } else {
        FROSTED_DISABLED_BORDER_MIN_CONTRAST
    }
    return when {
        isError -> ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.errorBorderColor,
            backgrounds = inputEnvelope,
            minRatio = chromeFloor,
        )

        isFocused -> ColorContrast.ensureMinContrastAgainstAll(
            fg = look.inputFocusedBorder,
            backgrounds = inputEnvelope,
            minRatio = chromeFloor,
        )

        !enabled -> ColorContrast.ensureMinContrastAgainstAll(
            fg = stateTokens.disabledBorderColor,
            backgrounds = inputEnvelope,
            minRatio = disabledBorderFloor,
        )

        else -> ColorContrast.ensureMinContrastAgainstAll(
            fg = look.inputUnfocusedBorder,
            backgrounds = inputEnvelope,
            minRatio = chromeFloor,
        )
    }
}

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
    val isFrostedSurface = look.surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedGlass = isFrostedSurface && glassEnabled
    val retroBevel = look.retroControlBevel
    val useRetroBevel = retroBevel.enabled
    val resolvedShape = shape ?: look.inputShape
    val effectiveIsError = isError || !errorMessage.isNullOrBlank()
    val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = LocalHighContrastEnabled.current)
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused = if (useFrostedGlass || useRetroBevel) {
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
        useFrostedGlass = useFrostedGlass,
        forceOpaqueContainer = isFrostedSurface && !glassEnabled,
    )
    if (useRetroBevel || useFrostedGlass) {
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
) {
    val layout = LocalLinkpointLayout.current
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

internal data class FrostedControlSurfaceSpec(
    val tint: Color,
    val effectiveTint: Color,
    val compositeEnvelope: List<Color>,
    val rimBorderColor: Color,
    val isLight: Boolean,
) {
    /**
     * Calibrates [rawForeground] against the full frosted [compositeEnvelope] so text or icons
     * meet [minRatio] (defaulting to [ColorContrast.WCAG_AA_TEXT], 4.5:1) over worst-case
     * `#000000` and `#FFFFFF` backdrops in both fallback and AGSL modes.
     */
    fun calibrateForeground(
        rawForeground: Color,
        minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    ): Color = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawForeground,
        backgrounds = compositeEnvelope,
        minRatio = minRatio,
    )
}

/**
 * Pure, JVM-testable resolver for translucent frosted control tints, surface polarity, and
 * contrast-clamped rim borders. Derives polarity from [baseContainer] via
 * [ColorContrast.isLightSurface], applies any active palette overlay before
 * [ColorContrast.resolveLiquidGlassTint], and clamps [rawBorderColor] against the full
 * [ColorContrast.liquidGlassCompositeEnvelope].
 */
internal fun resolveFrostedControlSurface(
    baseContainer: Color,
    alpha: Float,
    refractionStrength: Float,
    rawBorderColor: Color,
    look: ResolvedLook,
    highlight: Color,
    isLight: Boolean,
): FrostedControlSurfaceSpec {
    val opaqueBase = baseContainer.copy(alpha = 1f)
    val resolvedIsLight = if (baseContainer == Color.Unspecified || baseContainer == Color.Transparent) {
        isLight
    } else {
        ColorContrast.isLightSurface(opaqueBase)
    }
    val overlaidBase = if (look.paletteOverlayEnabled) {
        applyLiquidGlassOverlayTint(
            tint = opaqueBase,
            overlayColor = look.paletteOverlayColor,
            overlayOpacity = look.paletteOverlayOpacity,
            overlayBlendMode = look.paletteOverlayBlendMode,
        )
    } else {
        opaqueBase
    }
    val calibratedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = overlaidBase,
        alpha = alpha,
        highlight = highlight,
        isLight = resolvedIsLight,
        refractionStrength = refractionStrength,
    )
    val envelope = listOf(opaqueBase) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = calibratedTint,
        highlight = highlight,
        isLight = resolvedIsLight,
        refractionStrength = refractionStrength,
    )
    val rimBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawBorderColor,
        backgrounds = envelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return FrostedControlSurfaceSpec(
        tint = calibratedTint,
        effectiveTint = calibratedTint,
        compositeEnvelope = envelope,
        rimBorderColor = rimBorderColor,
        isLight = resolvedIsLight,
    )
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
        focusedTextColor = look.inputTextColor,
        unfocusedTextColor = look.inputTextColor,
        disabledTextColor = frostedStateColors?.disabledTextColor ?: stateTokens.disabledTextColor,
        errorTextColor = frostedStateColors?.errorTextColor ?: stateTokens.errorTextColor,
        focusedPlaceholderColor = look.inputPlaceholderColor,
        unfocusedPlaceholderColor = look.inputPlaceholderColor,
        disabledPlaceholderColor = frostedStateColors?.disabledPlaceholderColor ?: stateTokens.disabledPlaceholderColor,
        errorPlaceholderColor = frostedStateColors?.errorPlaceholderColor ?: stateTokens.errorPlaceholderColor,
        focusedLabelColor = look.inputFocusedLabelColor,
        unfocusedLabelColor = look.inputPlaceholderColor,
        disabledLabelColor = frostedStateColors?.disabledLabelColor ?: stateTokens.disabledLabelColor,
        errorLabelColor = frostedStateColors?.errorLabelColor ?: stateTokens.errorLabelColor,
        focusedLeadingIconColor = look.inputPlaceholderColor,
        unfocusedLeadingIconColor = look.inputPlaceholderColor,
        disabledLeadingIconColor = frostedStateColors?.disabledLeadingIconColor ?: stateTokens.disabledLeadingIconColor,
        errorLeadingIconColor = frostedStateColors?.errorLeadingIconColor ?: stateTokens.errorLeadingIconColor,
        focusedTrailingIconColor = look.inputPlaceholderColor,
        unfocusedTrailingIconColor = look.inputPlaceholderColor,
        disabledTrailingIconColor = frostedStateColors?.disabledTrailingIconColor ?: stateTokens.disabledTrailingIconColor,
        errorTrailingIconColor = frostedStateColors?.errorTrailingIconColor ?: stateTokens.errorTrailingIconColor,
        focusedSupportingTextColor = look.inputSupportingTextColor,
        unfocusedSupportingTextColor = look.inputSupportingTextColor,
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

/**
 * Accessible layout-pack modal alert dialog built on [ThemedDialog].
 *
 * Applies active layout-pack chrome (`modalChromeTokens`, `themedChromeSurfaceDecoration`,
 * `PanelSpineContainer`), TalkBack `paneTitle`, initial header focus and restoration via
 * [NonModalPanelFocusEffect], Escape dismissal via [shouldDismissOverlayOnKeyEvent],
 * `safeAreaChromePadding()`, `imePadding()`, optional vertical body scrolling via [scrollableBody],
 * `Modifier.semantics { heading() }` on [title], and 48dp minimum action button heights.
 */
@Composable
fun ThemedAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    containerColor: Color = Color.Unspecified,
    iconContentColor: Color = Color.Unspecified,
    titleContentColor: Color = Color.Unspecified,
    textContentColor: Color = Color.Unspecified,
    tonalElevation: Dp = Dp.Unspecified,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    playTransitionSound: Boolean = true,
    scrollableBody: Boolean = true,
    canDismiss: Boolean = true,
    paneTitleText: String = stringResource(R.string.shell_dialog_pane_title),
    headerFocusRequester: FocusRequester = remember { FocusRequester() },
    restoreFocusRequester: FocusRequester? = null,
    focusKey: Any? = Unit,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    ThemedDialog(
        onDismissRequest = onDismissRequest,
        headerContent = { style, focusRequester, _ ->
            if (style.topStripHeight > 0.dp) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(style.topStripHeight)
                        .background(accentColor),
                )
            }
            if (icon != null || title != null) {
                val headerBgModifier = when {
                    style.useMacAquaPinstripeHeader -> Modifier.macAquaPinstripe()
                    style.headerBackground != Color.Transparent -> Modifier.background(style.headerBackground)
                    else -> Modifier
                }
                val resolvedTitleColor = if (titleContentColor != Color.Unspecified) {
                    titleContentColor
                } else {
                    style.titleColor
                }
                val resolvedIconColor = if (iconContentColor != Color.Unspecified) {
                    iconContentColor
                } else {
                    resolvedTitleColor
                }
                val headerSpacing = if (style.headerSpacing > 0.dp) style.headerSpacing else 10.dp
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(headerBgModifier)
                        .padding(style.headerPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(headerSpacing),
                ) {
                    PanelLeadingDecoration(
                        badge = style.leadingBadge,
                        accentColor = accentColor,
                    )
                    if (icon != null) {
                        CompositionLocalProvider(LocalContentColor provides resolvedIconColor) {
                            icon()
                        }
                    }
                    if (title != null) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                                .linkpointFocusable()
                                .then(Modifier.semantics { heading() }),
                        ) {
                            CompositionLocalProvider(
                                LocalContentColor provides resolvedTitleColor,
                                LocalTextStyle provides style.titleStyle,
                            ) {
                                title()
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .focusRequester(focusRequester)
                                .linkpointFocusable(),
                        )
                    }
                }
                PanelDividerRule(style)
            } else {
                Box(
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .linkpointFocusable(),
                )
            }
        },
        modifier = modifier,
        accentColor = accentColor,
        shape = shape,
        containerColor = containerColor,
        contentColor = textContentColor,
        tonalElevation = tonalElevation,
        scrollableBody = scrollableBody,
        paneTitleText = paneTitleText,
        properties = properties,
        playTransitionSound = playTransitionSound,
        canDismiss = canDismiss,
        headerFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = focusKey,
        dismissButton = dismissButton?.let { dismissContent ->
            {
                Box(
                    modifier = Modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
                    contentAlignment = Alignment.Center,
                ) {
                    dismissContent()
                }
            }
        },
        confirmButton = {
            Box(
                modifier = Modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
                contentAlignment = Alignment.Center,
            ) {
                confirmButton()
            }
        },
        content = text?.let { bodyContent ->
            {
                CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyMedium) {
                    bodyContent()
                }
            }
        },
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
    playInteractionSound: Boolean = true,
    respectLookChips: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
) {
    val look = LocalLinkpointLook.current
    if (respectLookChips && !look.chipsEnabled) return
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isFrostedSurface = look.surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedGlass = isFrostedSurface && glassEnabled
    val forceOpaqueContainer = isFrostedSurface && !glassEnabled
    val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = LocalHighContrastEnabled.current)
    val densityTokens = look.densityTokens
    val chipLabelHorizontalPadding = (densityTokens.menuItemHorizontalPadding - 10.dp).coerceAtLeast(0.dp)
    val chipLabelVerticalPadding = (densityTokens.controlVerticalPadding - 6.dp).coerceAtLeast(0.dp)
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedShape = shape ?: look.chipShape
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val retroBevel = look.retroControlBevel
    val isAquaSurface = !retroBevel.enabled &&
        !isRetroBevel &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN &&
        look.chipsEnabled
    val isGlossSurface = !retroBevel.enabled &&
        !isRetroBevel &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        look.chipsEnabled
    val glossChipTint = if (selected == true) look.chipActiveContainer else look.chipInactiveContainer
    val useAeroGloss = isGlossSurface &&
        enabled &&
        glossChipTint != Color.Transparent &&
        glossChipTint.alpha > 0f
    val applyAquaSelectedGel = isAquaSurface &&
        enabled &&
        selected == true &&
        look.chipActiveContainer.alpha > 0f
    val applyAquaUnselectedPorcelain = isAquaSurface && enabled && selected != true
    val aquaChipCornerRadius = resolveMacAquaControlCornerRadius(
        shape = shape,
        defaultShape = look.chipShape,
        fallbackCornerRadius = layout.cornerSmall,
    )
    val isPressed = if (retroBevel.enabled || isRetroBevel || isSkeuomorphBevel || applyAquaSelectedGel) {
        resolvedInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val aquaGelStyle = if (applyAquaSelectedGel) {
        resolveMacAquaButtonGelStyle(
            containerColor = look.chipActiveContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            foreground = look.chipActiveContent,
            alternateForeground = cs.onSurface,
            pressed = isPressed,
            cornerRadius = aquaChipCornerRadius,
        )
    } else {
        null
    }
    val chipBevelRaised = resolveRetroChipBevelRaised(
        selected = selected,
        isPressed = isPressed,
        tokens = retroBevel,
    )
    val chipBevelPolarity = resolveRetroBevelPolarity(
        selectedOrChecked = selected == true,
        pressed = isPressed,
    )
    val frostedChipSurface = if (useFrostedGlass && look.chipsEnabled) {
        val baseChipContainer = when {
            !enabled && selected == true -> stateTokens.chipDisabledSelectedContainerColor
            !enabled -> stateTokens.chipDisabledContainerColor
            selected == true -> look.chipActiveContainer
            else -> look.chipInactiveContainer
        }
        val frostedAlpha = if (selected == true) 0.88f else 0.76f
        resolveFrostedControlSurface(
            baseContainer = baseChipContainer,
            alpha = frostedAlpha,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rawBorderColor = look.chipBorderColor,
            look = look,
            highlight = lp.specularHighlight,
            isLight = lp.isLight,
        )
    } else {
        null
    }
    val frostedChipModifier = if (frostedChipSurface != null) {
        val chipRimColor = when {
            !enabled && selected == true -> stateTokens.chipDisabledSelectedBorderColor
            !enabled -> stateTokens.chipDisabledBorderColor
            selected == true -> look.chipActiveContainer
            else -> frostedChipSurface.rimBorderColor
        }
        val chipCornerRadii = resolveThemedSurfaceCornerRadii(resolvedShape)
        val frostedCornerRadius = chipCornerRadii?.let { maxOf(it.topStart, it.topEnd) }
            ?: resolveThemedSurfaceUniformCornerRadius(resolvedShape)
            ?: layout.cornerSmall.coerceAtLeast(10.dp)
        val frostedBottomCornerRadius = chipCornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
            ?: frostedCornerRadius
        Modifier
            .clip(resolvedShape)
            .liquidGlassSurface(
                tint = frostedChipSurface.effectiveTint,
                accent = cs.primary,
                highlight = lp.specularHighlight,
                cornerRadius = frostedCornerRadius,
                isLight = frostedChipSurface.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                glassEnabled = true,
                borderColor = chipRimColor,
                bottomCornerRadius = frostedBottomCornerRadius,
                rimWidth = look.controlBorderWidth,
                cornerRadii = chipCornerRadii,
            )
    } else {
        Modifier
    }
    val applyRetroBevel = retroBevel.enabled || isRetroBevel
    val retroBevelChipContainerColor = if (applyRetroBevel) {
        when {
            !enabled && selected == true -> stateTokens.chipDisabledSelectedContainerColor
            !enabled -> stateTokens.chipDisabledContainerColor
            selected == true -> look.chipActiveContainer
            else -> look.chipInactiveContainer
        }
    } else {
        Color.Transparent
    }
    val retroBevelChipSurfaceModifier = Modifier
        .clip(resolvedShape)
        .then(
            if (retroBevelChipContainerColor != Color.Transparent) {
                Modifier.background(retroBevelChipContainerColor, resolvedShape)
            } else {
                Modifier
            },
        )
    val sizedModifier = modifier
        .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
        .minimumInteractiveComponentSize()
        .linkpointFocusRingIndicator(resolvedInteractionSource)
        .then(
            when {
                retroBevel.enabled -> retroBevelChipSurfaceModifier.bevel3DFrame(
                    raised = chipBevelRaised,
                    thickness = retroBevel.thickness,
                )

                isRetroBevel -> retroBevelChipSurfaceModifier.retroBevelChrome(
                    look = look,
                    polarity = chipBevelPolarity,
                    doubleBevel = false,
                )

                isSkeuomorphBevel && look.chipsEnabled -> {
                    val chipCornerRadius = when {
                        resolvedShape == RectangleShape -> 0.dp
                        shape == null -> 999.dp
                        else -> layout.cornerSmall.coerceAtLeast(10.dp)
                    }
                    Modifier
                        .clip(resolvedShape)
                        .roundedTactileBevel(
                            cornerRadius = chipCornerRadius,
                            raised = selected != true && !isPressed,
                            drawRim = false,
                        )
                }

                useFrostedGlass -> frostedChipModifier

                aquaGelStyle != null ->
                    Modifier
                        .clip(resolvedShape)
                        .macAquaGel(
                            base = aquaGelStyle.base,
                            highlight = aquaGelStyle.highlight,
                            cornerRadius = aquaGelStyle.cornerRadius,
                        )

                applyAquaUnselectedPorcelain ->
                    Modifier
                        .clip(resolvedShape)
                        .macAquaPorcelainSurface(
                            cornerRadius = aquaChipCornerRadius,
                        )

                useAeroGloss ->
                    Modifier.themedAeroGlossControl(
                        tint = glossChipTint,
                        shape = resolvedShape,
                        defaultCornerRadius = layout.cornerSmall.coerceAtLeast(10.dp),
                        drawRim = true,
                    )

                else -> Modifier
            },
        )
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = resolvedShape,
            pointerIcon = PointerIcon.Hand,
            stateTokens = stateTokens,
            drawBorder = !applyRetroBevel && !isSkeuomorphBevel,
        )
    val densityPaddedLabel: @Composable () -> Unit = {
        Box(
            modifier = Modifier.padding(
                horizontal = chipLabelHorizontalPadding,
                vertical = chipLabelVerticalPadding,
            ),
        ) {
            label()
        }
    }

    if (!look.chipsEnabled) {
        val hairlineTokens = resolveHairlineChipTabTokens(
            selected = selected,
            enabled = enabled,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
        ThemedHairlineChipTab(
            onClick = onClick,
            label = densityPaddedLabel,
            modifier = modifier.themedInteractiveState(
                interactionSource = resolvedInteractionSource,
                enabled = enabled,
                shape = hairlineTokens.shape,
                pointerIcon = PointerIcon.Hand,
                stateTokens = stateTokens,
                drawBorder = false,
            ),
            selected = selected,
            enabled = enabled,
            playInteractionSound = playInteractionSound,
            leadingIcon = leadingIcon,
            interactionSource = resolvedInteractionSource,
            tokens = hairlineTokens,
            minTouchTarget = densityTokens.minTouchTarget,
            horizontalPadding = densityTokens.menuItemHorizontalPadding,
            verticalPadding = densityTokens.controlVerticalPadding,
        )
        return
    }

    CompositionLocalProvider(LocalFocusRingShape provides resolvedShape) {
        if (selected != null) {
            // ui-audio-primitive: ThemedFilterChip wraps Material3 FilterChip with UI audio
            FilterChip(
                selected = selected,
                onClick = {
                    if (playInteractionSound) {
                        performUiAudio(UiInteractionSound.SELECTION_TICK)
                    }
                    onClick()
                },
                label = densityPaddedLabel,
                modifier = sizedModifier,
                enabled = enabled,
                leadingIcon = leadingIcon,
                shape = resolvedShape,
                interactionSource = resolvedInteractionSource,
                colors = resolveThemedFilterChipColors(
                    selected = selected,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                    useFrostedGlass = useFrostedGlass,
                    forceOpaqueContainer = forceOpaqueContainer,
                    useAquaSelectedGel = aquaGelStyle != null,
                    aquaSelectedGelBase = aquaGelStyle?.base,
                    aquaSelectedGelContentColor = aquaGelStyle?.contentColor,
                    useAeroGloss = useAeroGloss,
                    frostedSurface = frostedChipSurface,
                    useRetroBevelContainer = applyRetroBevel,
                ),
                border = if (
                    shouldSuppressThemedFilterChipBorder(
                        isRetroBevel = isRetroBevel,
                        useFrostedGlass = useFrostedGlass,
                        useAeroGloss = useAeroGloss,
                        useAquaSelectedGel = aquaGelStyle != null,
                    )
                ) {
                    null
                } else {
                    resolveThemedFilterChipBorder(
                        enabled = enabled,
                        selected = selected,
                        look = look,
                        colorScheme = cs,
                        stateTokens = stateTokens,
                    )
                },
            )
        } else {
            // ui-audio-primitive: ThemedAssistChip wraps Material3 AssistChip with UI audio
            AssistChip(
                onClick = {
                    if (playInteractionSound) {
                        performUiAudio(UiInteractionSound.BUTTON_TAP)
                    }
                    onClick()
                },
                label = densityPaddedLabel,
                modifier = sizedModifier,
                enabled = enabled,
                leadingIcon = leadingIcon,
                shape = resolvedShape,
                interactionSource = resolvedInteractionSource,
                colors = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                    useFrostedGlass = useFrostedGlass,
                    forceOpaqueContainer = forceOpaqueContainer,
                    useAeroGloss = useAeroGloss,
                    frostedSurface = frostedChipSurface,
                    useRetroBevelContainer = applyRetroBevel,
                ),
                border = if (isRetroBevel || useFrostedGlass || useAeroGloss) {
                    null
                } else {
                    resolveThemedAssistChipBorder(
                        enabled = enabled,
                        look = look,
                        colorScheme = cs,
                        stateTokens = stateTokens,
                    )
                },
            )
        }
    }
}

@Composable
internal fun resolveThemedFilterChipColors(
    selected: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
    useFrostedGlass: Boolean = false,
    forceOpaqueContainer: Boolean = false,
    useAquaSelectedGel: Boolean = false,
    aquaSelectedGelBase: Color? = null,
    aquaSelectedGelContentColor: Color? = null,
    useAeroGloss: Boolean = false,
    frostedSurface: FrostedControlSurfaceSpec? = null,
    useRetroBevelContainer: Boolean = false,
): SelectableChipColors {
    val disabledContentColor = if (selected) {
        stateTokens.chipDisabledSelectedContentColor
    } else {
        stateTokens.chipDisabledContentColor
    }
    val inactiveContainer = when {
        useRetroBevelContainer || useFrostedGlass || useAeroGloss -> Color.Transparent
        forceOpaqueContainer -> look.chipInactiveContainer.copy(alpha = 1f)
        else -> look.chipInactiveContainer
    }
    val activeContainer = when {
        useRetroBevelContainer || useFrostedGlass || useAquaSelectedGel || useAeroGloss -> Color.Transparent
        forceOpaqueContainer -> look.chipActiveContainer.copy(alpha = 1f)
        else -> look.chipActiveContainer
    }
    val selectedContentColor = when {
        useFrostedGlass && frostedSurface != null ->
            frostedSurface.calibrateForeground(look.chipActiveContent)

        useAquaSelectedGel && aquaSelectedGelContentColor != null ->
            aquaSelectedGelContentColor

        useAquaSelectedGel && aquaSelectedGelBase != null ->
            ColorContrast.bestOnColor(
                container = aquaSelectedGelBase.copy(alpha = 1f),
                preferred = look.chipActiveContent,
                alternate = colorScheme.onSurface,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )

        else -> look.chipActiveContent
    }
    val inactiveContentColor = if (useFrostedGlass && frostedSurface != null) {
        frostedSurface.calibrateForeground(look.chipInactiveContent)
    } else {
        look.chipInactiveContent
    }
    val disabledContainer = when {
        useRetroBevelContainer || useFrostedGlass -> Color.Transparent
        forceOpaqueContainer -> stateTokens.chipDisabledContainerColor.copy(alpha = 1f)
        else -> stateTokens.chipDisabledContainerColor
    }
    val disabledSelectedContainer = when {
        useRetroBevelContainer || useFrostedGlass -> Color.Transparent
        forceOpaqueContainer -> stateTokens.chipDisabledSelectedContainerColor.copy(alpha = 1f)
        else -> stateTokens.chipDisabledSelectedContainerColor
    }
    return FilterChipDefaults.filterChipColors(
        containerColor = inactiveContainer,
        labelColor = inactiveContentColor,
        iconColor = inactiveContentColor,
        disabledContainerColor = disabledContainer,
        disabledLabelColor = disabledContentColor,
        disabledLeadingIconColor = disabledContentColor,
        disabledTrailingIconColor = disabledContentColor,
        selectedContainerColor = activeContainer,
        disabledSelectedContainerColor = disabledSelectedContainer,
        selectedLabelColor = selectedContentColor,
        selectedLeadingIconColor = selectedContentColor,
    )
}

@Composable
internal fun resolveThemedFilterChipBorder(
    enabled: Boolean,
    selected: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): BorderStroke? = if (look.retroControlBevel.enabled || look.look.card == CardStyle.TONAL) {
    null
} else {
    FilterChipDefaults.filterChipBorder(
        enabled = enabled,
        selected = selected,
        borderColor = look.chipBorderColor,
        selectedBorderColor = look.chipActiveContainer,
        disabledBorderColor = stateTokens.chipDisabledBorderColor,
        disabledSelectedBorderColor = stateTokens.chipDisabledSelectedBorderColor,
        borderWidth = look.controlBorderWidth,
        selectedBorderWidth = look.controlBorderWidth,
    )
}

@Composable
internal fun resolveThemedAssistChipColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
    useFrostedGlass: Boolean = false,
    forceOpaqueContainer: Boolean = false,
    useAeroGloss: Boolean = false,
    frostedSurface: FrostedControlSurfaceSpec? = null,
    useRetroBevelContainer: Boolean = false,
): ChipColors {
    val inactiveContentColor = if (useFrostedGlass && frostedSurface != null) {
        frostedSurface.calibrateForeground(look.chipInactiveContent)
    } else {
        look.chipInactiveContent
    }
    return AssistChipDefaults.assistChipColors(
        containerColor = when {
            useRetroBevelContainer || useFrostedGlass || useAeroGloss -> Color.Transparent
            forceOpaqueContainer -> look.chipInactiveContainer.copy(alpha = 1f)
            else -> look.chipInactiveContainer
        },
        labelColor = inactiveContentColor,
        leadingIconContentColor = inactiveContentColor,
        disabledContainerColor = when {
            useRetroBevelContainer || useFrostedGlass -> Color.Transparent
            forceOpaqueContainer -> stateTokens.chipDisabledContainerColor.copy(alpha = 1f)
            else -> stateTokens.chipDisabledContainerColor
        },
        disabledLabelColor = stateTokens.chipDisabledContentColor,
        disabledLeadingIconContentColor = stateTokens.chipDisabledContentColor,
    )
}

@Composable
internal fun resolveThemedAssistChipBorder(
    enabled: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): BorderStroke? = if (look.retroControlBevel.enabled || look.look.card == CardStyle.TONAL) {
    null
} else {
    AssistChipDefaults.assistChipBorder(
        enabled = enabled,
        borderColor = look.chipBorderColor,
        disabledBorderColor = stateTokens.chipDisabledBorderColor,
        borderWidth = look.controlBorderWidth,
    )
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
    val look = LocalLinkpointLook.current
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val performUiAudio = rememberUiAudioPerformer()
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    CompositionLocalProvider(LocalFocusRingShape provides look.controlTrackShape) {
        Box(
            modifier = modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .hoverable(interactionSource = interactionSource, enabled = enabled)
                .themedPointerHoverIcon(enabled = enabled, icon = PointerIcon.Hand)
                // ui-audio-primitive: ThemedSwitch wraps Compose toggleable with toggle UI audio
                .toggleable(
                    value = checked,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = { next ->
                        LinkpointHaptics.performToggle(view, next, hapticsEnabled)
                        onCheckedChange(next)
                        LinkpointUiAudio.performToggle(performUiAudio, next)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            SkinSwitchIndicator(
                checked = checked,
                enabled = enabled,
                hovered = isHovered,
                pressed = isPressed,
            )
        }
    }
}

/**
 * Standalone skin-native interactive checkbox wrapping [SkinCheckboxIndicator] with >= 48dp
 * touch target, haptics, and `Role.Checkbox` semantics for inline selection slots where a
 * full [ThemedCheckboxRow] is not applicable.
 */
@Composable
fun ThemedCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (onCheckedChange == null) {
        SkinCheckboxIndicator(checked = checked, enabled = enabled, modifier = modifier)
        return
    }
    val look = LocalLinkpointLook.current
    val view = LocalView.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val performUiAudio = rememberUiAudioPerformer()
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    CompositionLocalProvider(LocalFocusRingShape provides look.checkboxShape) {
        Box(
            modifier = modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .hoverable(interactionSource = interactionSource, enabled = enabled)
                .themedPointerHoverIcon(enabled = enabled, icon = PointerIcon.Hand)
                // ui-audio-primitive: ThemedCheckbox wraps Compose toggleable with toggle UI audio
                .toggleable(
                    value = checked,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onValueChange = { next ->
                        LinkpointHaptics.performToggle(view, next, hapticsEnabled)
                        onCheckedChange(next)
                        LinkpointUiAudio.performToggle(performUiAudio, next)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            SkinCheckboxIndicator(
                checked = checked,
                enabled = enabled,
                hovered = isHovered,
                pressed = isPressed,
            )
        }
    }
}

/**
 * Visual rule style for [ThemedHorizontalDivider] and [ThemedVerticalDivider].
 *
 * - [SINGLE]: Standard structural separator using the active pack's resolved `controlBorderWidth`
 *   (`1.dp` or `1.5.dp`) and WCAG-verified `headerDividerColor`.
 * - [DOUBLE_EDITORIAL]: Dual-rule editorial separator pairing a primary heavy rule with a
 *   secondary hairline rule (`0.5.dp`) separated by a `2.dp` gap, matching editorial headers.
 * - [SUBTLE]: Hairline-weight subtle divider preserving WCAG AA chrome contrast (`>= 3.0:1`)
 *   while stepping thickness down proportionally to the active pack's border weight.
 */
enum class ThemedDividerStyle {
    SINGLE,
    DOUBLE_EDITORIAL,
    SUBTLE,
}

@Immutable
internal data class ResolvedThemedDividerStyle(
    val color: Color,
    val thickness: Dp,
    val secondaryColor: Color,
    val secondaryThickness: Dp,
    val doubleRuleGap: Dp = 2.dp,
    val isEtchedBevel: Boolean = false,
)

private const val HIGH_CONTRAST_DIVIDER_CHROME_FLOOR = 4.5

internal fun resolveThemedDividerStyle(
    look: ResolvedLook,
    style: ThemedDividerStyle = ThemedDividerStyle.SINGLE,
    surfaceColor: Color = look.cardSurface,
    highContrast: Boolean = false,
): ResolvedThemedDividerStyle {
    val chromeFloor = if (highContrast) HIGH_CONTRAST_DIVIDER_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
    val bgRef = when {
        surfaceColor == Color.Transparent || surfaceColor == Color.Unspecified || surfaceColor.alpha <= 0f ->
            look.cardContrastSurface.copy(alpha = 1f)

        surfaceColor.alpha < 1f ->
            ColorContrast.blend(look.panelSurface.copy(alpha = 1f), surfaceColor, surfaceColor.alpha)

        else -> surfaceColor
    }
    val verifiedColor = ColorContrast.ensureMinContrast(
        look.headerDividerColor,
        bgRef,
        chromeFloor,
    )
    val baseThickness = look.controlBorderWidth
    return when (style) {
        ThemedDividerStyle.SINGLE -> ResolvedThemedDividerStyle(
            color = verifiedColor,
            thickness = baseThickness,
            secondaryColor = verifiedColor,
            secondaryThickness = baseThickness,
            isEtchedBevel = look.usesRetroBevelChrome(),
        )

        ThemedDividerStyle.DOUBLE_EDITORIAL -> {
            val primaryColor = ColorContrast.ensureMinContrast(
                look.cardContentColor,
                bgRef,
                chromeFloor,
            )
            ResolvedThemedDividerStyle(
                color = primaryColor,
                thickness = (baseThickness * 1.5f).coerceAtLeast(1.5.dp),
                secondaryColor = verifiedColor,
                secondaryThickness = 0.5.dp,
                doubleRuleGap = 2.dp,
            )
        }

        ThemedDividerStyle.SUBTLE -> {
            val subtleThickness = (baseThickness * 0.5f).coerceAtLeast(0.5.dp)
            ResolvedThemedDividerStyle(
                color = verifiedColor,
                thickness = subtleThickness,
                secondaryColor = verifiedColor,
                secondaryThickness = subtleThickness,
            )
        }
    }
}

/**
 * Pack-tokenized horizontal divider driven by [LocalLinkpointLook] for border thickness
 * (`controlBorderWidth`, `1.dp` or `1.5.dp`) and WCAG-verified `headerDividerColor`,
 * supporting [ThemedDividerStyle.SINGLE], [ThemedDividerStyle.DOUBLE_EDITORIAL], and
 * [ThemedDividerStyle.SUBTLE] variants. Under retro bevel packs (`WIN95_CLASSIC`,
 * `WINAMP_CLASSIC`), default [ThemedDividerStyle.SINGLE] dividers render a 2-layer
 * etched 3D groove (shadow rule followed by highlight rule).
 */
@Composable
fun ThemedHorizontalDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = Dp.Unspecified,
    color: Color = Color.Unspecified,
    style: ThemedDividerStyle = ThemedDividerStyle.SINGLE,
) {
    val resolvedStyle = resolveThemedDividerStyle(
        look = LocalLinkpointLook.current,
        style = style,
        highContrast = LocalHighContrastEnabled.current,
    )
    val effectiveThickness = if (thickness != Dp.Unspecified) thickness else resolvedStyle.thickness
    val effectiveColor = if (color != Color.Unspecified) color else resolvedStyle.color
    val useEtchedBevel = resolvedStyle.isEtchedBevel &&
        color == Color.Unspecified &&
        thickness == Dp.Unspecified
    when {
        style == ThemedDividerStyle.DOUBLE_EDITORIAL -> {
            Column(modifier = modifier) {
                HorizontalDivider(
                    thickness = effectiveThickness,
                    color = effectiveColor,
                )
                Spacer(Modifier.height(resolvedStyle.doubleRuleGap))
                HorizontalDivider(
                    thickness = resolvedStyle.secondaryThickness,
                    color = resolvedStyle.secondaryColor,
                )
            }
        }

        useEtchedBevel -> {
            val lp = LocalLinkpoint.current
            val cs = MaterialTheme.colorScheme
            val bevelColors = resolveBevel3DColors(
                isLight = lp.isLight,
                specularHighlight = lp.specularHighlight,
                surfaceBright = cs.surfaceBright,
                scrim = cs.scrim,
            )
            val layerThickness = (effectiveThickness / 2f).coerceAtLeast(1.dp)
            Column(modifier = modifier) {
                HorizontalDivider(
                    thickness = layerThickness,
                    color = bevelColors.outerDark,
                )
                HorizontalDivider(
                    thickness = layerThickness,
                    color = bevelColors.outerLight,
                )
            }
        }

        else -> HorizontalDivider(
            modifier = modifier,
            thickness = effectiveThickness,
            color = effectiveColor,
        )
    }
}

/**
 * Pack-tokenized vertical divider driven by [LocalLinkpointLook] for border thickness
 * (`controlBorderWidth`, `1.dp` or `1.5.dp`) and WCAG-verified `headerDividerColor`,
 * supporting [ThemedDividerStyle.SINGLE], [ThemedDividerStyle.DOUBLE_EDITORIAL], and
 * [ThemedDividerStyle.SUBTLE] variants. Under retro bevel packs (`WIN95_CLASSIC`,
 * `WINAMP_CLASSIC`), default [ThemedDividerStyle.SINGLE] dividers render a 2-layer
 * etched 3D groove (shadow rule followed by highlight rule).
 */
@Composable
fun ThemedVerticalDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = Dp.Unspecified,
    color: Color = Color.Unspecified,
    style: ThemedDividerStyle = ThemedDividerStyle.SINGLE,
) {
    val resolvedStyle = resolveThemedDividerStyle(
        look = LocalLinkpointLook.current,
        style = style,
        highContrast = LocalHighContrastEnabled.current,
    )
    val effectiveThickness = if (thickness != Dp.Unspecified) thickness else resolvedStyle.thickness
    val effectiveColor = if (color != Color.Unspecified) color else resolvedStyle.color
    val useEtchedBevel = resolvedStyle.isEtchedBevel &&
        color == Color.Unspecified &&
        thickness == Dp.Unspecified
    when {
        style == ThemedDividerStyle.DOUBLE_EDITORIAL -> {
            Row(modifier = modifier) {
                VerticalDivider(
                    thickness = effectiveThickness,
                    color = effectiveColor,
                )
                Spacer(Modifier.width(resolvedStyle.doubleRuleGap))
                VerticalDivider(
                    thickness = resolvedStyle.secondaryThickness,
                    color = resolvedStyle.secondaryColor,
                )
            }
        }

        useEtchedBevel -> {
            val lp = LocalLinkpoint.current
            val cs = MaterialTheme.colorScheme
            val bevelColors = resolveBevel3DColors(
                isLight = lp.isLight,
                specularHighlight = lp.specularHighlight,
                surfaceBright = cs.surfaceBright,
                scrim = cs.scrim,
            )
            val layerThickness = (effectiveThickness / 2f).coerceAtLeast(1.dp)
            Row(modifier = modifier) {
                VerticalDivider(
                    thickness = layerThickness,
                    color = bevelColors.outerDark,
                )
                VerticalDivider(
                    thickness = layerThickness,
                    color = bevelColors.outerLight,
                )
            }
        }

        else -> VerticalDivider(
            modifier = modifier,
            thickness = effectiveThickness,
            color = effectiveColor,
        )
    }
}

internal const val THEMED_TAB_ROW_INDICATOR_TAG = "themed_tab_row_indicator"

/**
 * Themed primary tab row driven by [LocalLinkpointLook] for default container color,
 * WCAG-verified content color, divider color, and indicator shape (from [resolveThemedTabRowStyle]).
 * Screen files use this instead of raw Material 3 `PrimaryTabRow` so tab chrome stays
 * behind the themed-control boundary (`LookTokenAndControlContractTest`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedTabRow(
    selectedTabIndex: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
    ).containerColor,
    contentColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
    ).contentColor,
    dividerColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
    ).dividerColor,
    indicatorShape: Shape = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
    ).indicatorShape,
    scrollable: Boolean = false,
    tabs: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val isRetroBevel = look.usesRetroBevelChrome()
    val isPivot = look.look.seg == SegStyle.PIVOT
    val isTextSeg = look.look.seg == SegStyle.TEXT
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val isFrostedSurface = look.surfaceTreatment == SurfaceTreatment.FROSTED
    val isAquaPorcelain = !isRetroBevel && look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val isGlossSurface = !isRetroBevel && look.surfaceTreatment == SurfaceTreatment.GLOSS
    val nestedInFrostedHost = isFrostedSurface && glassEnabled && inFrostedHost
    val useFrostedGlass = isFrostedSurface && glassEnabled && !inFrostedHost && containerColor != Color.Transparent
    val useAquaPorcelainRow = isAquaPorcelain && containerColor != Color.Transparent
    val useAeroGlossRow = isGlossSurface && containerColor != Color.Transparent && containerColor.alpha > 0f
    val tabRowStyle = resolveThemedTabRowStyle(
        look = look,
        inFrostedHost = inFrostedHost,
        glassEnabled = glassEnabled,
        colorScheme = cs,
    )
    val effectiveContainerColor = when {
        useFrostedGlass || useAeroGlossRow -> Color.Transparent

        nestedInFrostedHost && containerColor != Color.Transparent -> resolveFrostedInsetContainerColor(
            colorScheme = cs,
            isLight = look.isLight,
        )

        isFrostedSurface && !glassEnabled && containerColor != Color.Transparent -> containerColor.copy(alpha = 1f)

        else -> containerColor
    }
    val frostedTabRowModifier = if (useFrostedGlass) {
        Modifier.themedLiquidGlass(
            cornerRadius = 0.dp,
            alpha = ColorContrast.LIQUID_GLASS_TAB_ROW_ALPHA,
            refractionStrength = ColorContrast.LIQUID_GLASS_TAB_ROW_REFRACTION,
            borderColor = dividerColor,
            tintOverride = containerColor,
            rimWidth = tabRowStyle.dividerThickness,
        )
    } else {
        Modifier
    }
    val aquaPorcelainTabRowModifier = if (useAquaPorcelainRow) {
        Modifier.macAquaPorcelainSurface(cornerRadius = 0.dp)
    } else {
        Modifier
    }
    val aeroGlossTabRowModifier = if (useAeroGlossRow) {
        Modifier.themedAeroGlossControl(
            tint = containerColor,
            shape = RectangleShape,
            defaultCornerRadius = 0.dp,
            drawRim = false,
            clipToShape = false,
        )
    } else {
        Modifier
    }
    val rowModifier = modifier
        .then(frostedTabRowModifier)
        .then(aquaPorcelainTabRowModifier)
        .then(aeroGlossTabRowModifier)
        .retroBevelChrome(
            look = look,
            polarity = RetroBevelPolarity.SUNKEN,
            doubleBevel = false,
        )
        .then(
            if (isSkeuomorphBevel) {
                Modifier.roundedTactileBevel(
                    cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                    raised = false,
                    drawRim = false,
                )
            } else {
                Modifier
            },
        )
    val tabRowDivider: @Composable () -> Unit = if (useFrostedGlass || !tabRowStyle.showDivider) {
        {}
    } else {
        {
            ThemedHorizontalDivider(
                thickness = tabRowStyle.dividerThickness,
                color = dividerColor,
            )
        }
    }
    val wrappedTabs: @Composable () -> Unit = if (useFrostedGlass) {
        {
            FrostedBackdropScope(
                active = true,
                containerTint = containerColor,
                rawContentColor = contentColor,
                glassAlpha = ColorContrast.LIQUID_GLASS_TAB_ROW_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_TAB_ROW_REFRACTION,
            ) {
                tabs()
            }
        }
    } else {
        tabs
    }
    if (scrollable) {
        PrimaryScrollableTabRow(
            selectedTabIndex = selectedTabIndex,
            modifier = rowModifier,
            containerColor = effectiveContainerColor,
            contentColor = contentColor,
            edgePadding = 0.dp,
            indicator = {
                if (tabRowStyle.showIndicator) {
                    if (isPivot || isTextSeg) {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = Modifier
                                .tabIndicatorOffset(selectedTabIndex, matchContentSize = true)
                                .testTag(THEMED_TAB_ROW_INDICATOR_TAG),
                            width = Dp.Unspecified,
                            height = 2.dp,
                            color = contentColor,
                            shape = if (isPivot) RectangleShape else indicatorShape,
                        )
                    } else {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = Modifier
                                .tabIndicatorOffset(selectedTabIndex, matchContentSize = true)
                                .testTag(THEMED_TAB_ROW_INDICATOR_TAG),
                            width = Dp.Unspecified,
                            color = contentColor,
                            shape = indicatorShape,
                        )
                    }
                }
            },
            divider = tabRowDivider,
            tabs = wrappedTabs,
        )
    } else {
        PrimaryTabRow(
            selectedTabIndex = selectedTabIndex,
            modifier = rowModifier,
            containerColor = effectiveContainerColor,
            contentColor = contentColor,
            indicator = {
                if (tabRowStyle.showIndicator) {
                    if (isPivot || isTextSeg) {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = Modifier
                                .tabIndicatorOffset(selectedTabIndex, matchContentSize = true)
                                .testTag(THEMED_TAB_ROW_INDICATOR_TAG),
                            width = Dp.Unspecified,
                            height = 2.dp,
                            color = contentColor,
                            shape = if (isPivot) RectangleShape else indicatorShape,
                        )
                    } else {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = Modifier
                                .tabIndicatorOffset(selectedTabIndex, matchContentSize = true)
                                .testTag(THEMED_TAB_ROW_INDICATOR_TAG),
                            width = Dp.Unspecified,
                            color = contentColor,
                            shape = indicatorShape,
                        )
                    }
                }
            },
            divider = tabRowDivider,
            tabs = wrappedTabs,
        )
    }
}

/**
 * Look-driven wrapper around Material 3 [Tab] applying [LocalLinkpointLook] selection colors,
 * typography emphasis, focus ring shape (`navIndicatorShape`), the `48.dp` minimum
 * touch-target floor, and [UiInteractionSound.TAB_SWITCH] interaction audio on unselected taps.
 */
@Composable
fun ThemedTab(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    text: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    selectedContentColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
    ).contentColor,
    unselectedContentColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
    ).unselectedContentColor,
    interactionSource: MutableInteractionSource? = null,
    sound: UiInteractionSound? = UiInteractionSound.TAB_SWITCH,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val performUiAudio = LocalUiAudioFeedback.current
    val isPivot = look.look.seg == SegStyle.PIVOT
    val baseLabelStyle = if (isPivot) {
        MaterialTheme.typography.titleSmall
    } else {
        MaterialTheme.typography.labelLarge
    }
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val stateTokens = rememberThemedControlStateTokens()
    val tabBevelPolarity = rememberRetroBevelPolarity(look, resolvedInteractionSource, selectedOrChecked = selected)
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val applyAquaTabGel = !isRetroBevel &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN &&
        selected &&
        enabled &&
        cs.primaryContainer.alpha > 0f
    val applyAeroTabGloss = !isRetroBevel &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        selected &&
        enabled &&
        cs.primaryContainer.alpha > 0f
    val isTabPressed = if (isSkeuomorphBevel || applyAquaTabGel) {
        resolvedInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val aquaGelStyle = if (applyAquaTabGel) {
        resolveMacAquaButtonGelStyle(
            containerColor = cs.primaryContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
            foreground = selectedContentColor,
            alternateForeground = cs.onSurface,
            pressed = isTabPressed,
            cornerRadius = layout.navIndicatorRadius.topStart,
        )
    } else {
        null
    }
    val effectiveSelectedContentColor = when {
        aquaGelStyle != null -> aquaGelStyle.contentColor ?: selectedContentColor

        applyAeroTabGloss -> ColorContrast.bestOnGlossedColor(
            base = cs.primaryContainer,
            highlight = ColorContrast.specularHighlightFor(cs, lp),
            preferred = selectedContentColor,
            alternate = cs.onPrimaryContainer,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )

        else -> selectedContentColor
    }
    val styledText: (@Composable () -> Unit)? = text?.let { content ->
        {
            val tabTextStyle = baseLabelStyle.copy(
                fontWeight = when {
                    isPivot && selected -> FontWeight.SemiBold
                    isPivot -> FontWeight.Normal
                    selected -> FontWeight.Bold
                    else -> baseLabelStyle.fontWeight
                },
            )
            CompositionLocalProvider(LocalTextStyle provides tabTextStyle) {
                content()
            }
        }
    }
    CompositionLocalProvider(LocalFocusRingShape provides look.navIndicatorShape) {
        // ui-audio-primitive: ThemedTab wraps Material3 Tab with selection UI audio
        Tab(
            selected = selected,
            onClick = {
                if (!selected && sound != null) {
                    performUiAudio(sound)
                }
                onClick()
            },
            modifier = modifier
                .defaultMinSize(minHeight = look.densityTokens.minTouchTarget)
                .themedInteractiveState(
                    interactionSource = resolvedInteractionSource,
                    enabled = enabled,
                    shape = look.navIndicatorShape,
                    pointerIcon = PointerIcon.Hand,
                    stateTokens = stateTokens,
                    drawBorder = shouldDrawInteractiveBorderForTabStyle(
                        segStyle = look.look.seg,
                        isRetroBevel = isRetroBevel,
                        isSkeuomorphBevel = isSkeuomorphBevel,
                    ),
                )
                .linkpointFocusRingIndicator(resolvedInteractionSource, shape = look.navIndicatorShape)
                .retroBevelChrome(
                    look = look,
                    polarity = tabBevelPolarity,
                    doubleBevel = false,
                )
                .then(
                    when {
                        isSkeuomorphBevel ->
                            Modifier
                                .clip(look.navIndicatorShape)
                                .roundedTactileBevel(
                                    cornerRadius = layout.navIndicatorRadius.topStart,
                                    bottomCornerRadius = layout.navIndicatorRadius.bottomStart,
                                    raised = !selected && !isTabPressed,
                                    drawRim = true,
                                )

                        aquaGelStyle != null ->
                            Modifier
                                .clip(look.navIndicatorShape)
                                .macAquaGel(
                                    base = aquaGelStyle.base,
                                    highlight = aquaGelStyle.highlight,
                                    cornerRadius = aquaGelStyle.cornerRadius,
                                )

                        applyAeroTabGloss ->
                            Modifier.themedAeroGlossControl(
                                tint = cs.primaryContainer,
                                shape = look.navIndicatorShape,
                                defaultCornerRadius = layout.navIndicatorRadius.topStart,
                                drawRim = true,
                            )

                        else -> Modifier
                    },
                )
                .themedEnabledState(enabled, stateTokens.disabledAlpha),
            enabled = enabled,
            text = styledText,
            icon = icon,
            selectedContentColor = effectiveSelectedContentColor,
            unselectedContentColor = unselectedContentColor,
            interactionSource = resolvedInteractionSource,
        )
    }
}

/**
 * String-label overload of [ThemedTab] that automatically applies locale-aware lowercasing
 * under [SegStyle.PIVOT] while keeping single-line ellipsized labels. When [compactLabel] is
 * provided and horizontal tab space is too narrow to fit [label] on a single line, automatically
 * falls back to [compactLabel] so critical tab labels remain readable without ellipsis.
 */
@Composable
fun ThemedTab(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: (@Composable () -> Unit)? = null,
    selectedContentColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
    ).contentColor,
    unselectedContentColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
    ).unselectedContentColor,
    interactionSource: MutableInteractionSource? = null,
    sound: UiInteractionSound? = UiInteractionSound.TAB_SWITCH,
    compactLabel: String? = null,
) {
    val look = LocalLinkpointLook.current
    val configuration = LocalConfiguration.current
    val windowWidthDp = rememberWindowWidthDp()
    val currentLocale = configuration.locales.get(0) ?: Locale.getDefault()
    val displayLabel = if (look.look.seg == SegStyle.PIVOT) {
        label.lowercase(currentLocale)
    } else {
        label
    }
    val displayCompactLabel = compactLabel?.let { compact ->
        if (look.look.seg == SegStyle.PIVOT) {
            compact.lowercase(currentLocale)
        } else {
            compact
        }
    }
    ThemedTab(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        text = {
            if (displayCompactLabel != null && displayCompactLabel != displayLabel) {
                val textStyle = LocalTextStyle.current
                var useCompactLabel by remember(
                    displayLabel,
                    displayCompactLabel,
                    textStyle,
                    windowWidthDp,
                    currentEffectiveFontScale(),
                ) {
                    mutableStateOf(false)
                }
                Text(
                    text = if (useCompactLabel) displayCompactLabel else displayLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { layoutResult ->
                        if (!useCompactLabel) {
                            val ellipsized = (0 until layoutResult.lineCount).any { line ->
                                layoutResult.isLineEllipsized(line)
                            }
                            if (layoutResult.didOverflowWidth || ellipsized) {
                                useCompactLabel = true
                            }
                        }
                    },
                )
            } else {
                Text(
                    text = displayLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        icon = icon,
        selectedContentColor = selectedContentColor,
        unselectedContentColor = unselectedContentColor,
        interactionSource = interactionSource,
        sound = sound,
    )
}

/**
 * Semantic container role for [ThemedSurface], mapping to [ResolvedLook] shape, surface color,
 * border, and elevation tokens without imposing `ColumnScope` or card accent bars.
 */
enum class ThemedSurfaceRole {
    CARD,
    TILE,
    BADGE,
    PANEL,
    VIEWPORT_OVERLAY,
}

@Immutable
internal data class ThemedSurfaceStyle(
    val shape: Shape,
    val containerColor: Color,
    val contentColor: Color,
    val border: BorderStroke?,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
) {
    val elevation: Dp
        get() = shadowElevation
}

@Immutable
internal data class ThemedButtonGlossStyle(
    val highlightColor: Color,
    val sheenPeak: Float,
    val sheenFloor: Float,
    val topEdgeAlpha: Float,
)

internal fun resolveThemedButtonGlossStyle(
    glossBase: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    glassEnabled: Boolean = true,
): ThemedButtonGlossStyle {
    val highlightColor = ColorContrast.specularHighlightFor(colorScheme, extra)
    val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(glossBase))
    val sheenPeak = if (glassEnabled) upperPeak else upperPeak * 0.75f
    val sheenFloor = sheenPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO
    val topEdgeAlpha = (sheenPeak * 1.8f).coerceAtMost(ColorContrast.AERO_GLOSS_LIGHT_PEAK * 1.8f)
    return ThemedButtonGlossStyle(
        highlightColor = highlightColor,
        sheenPeak = sheenPeak,
        sheenFloor = sheenFloor,
        topEdgeAlpha = topEdgeAlpha,
    )
}

internal fun resolveThemedSurfaceStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    elevation: Dp? = null,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    allowSurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
): ThemedSurfaceStyle {
    val resolvedShape = shape ?: when (role) {
        ThemedSurfaceRole.CARD -> look.cardShape
        ThemedSurfaceRole.TILE -> look.tileShape
        ThemedSurfaceRole.BADGE -> look.badgeShape
        ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.panelShape
    }
    val resolvedContainer = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = colorScheme,
        role = role,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
    )
    val usesDefaultCardSurface = role == ThemedSurfaceRole.CARD &&
        (containerColor == null || resolvedContainer != containerColor)
    val contrastBg = when {
        resolvedContainer == Color.Transparent -> colorScheme.surface
        resolvedContainer.alpha < 1f -> resolvedContainer.compositeOver(colorScheme.surface)
        else -> resolvedContainer
    }
    val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS && resolvedContainer != Color.Transparent
    val resolvedContent = contentColor ?: if (isGloss) {
        val glossHighlight = ColorContrast.specularHighlightFor(colorScheme)
        ColorContrast.bestOnGlossedColor(
            base = contrastBg,
            highlight = glossHighlight,
            preferred = if (usesDefaultCardSurface) {
                look.cardContentColor
            } else {
                colorScheme.onSurface
            },
            alternate = colorScheme.onBackground,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    } else if (usesDefaultCardSurface) {
        look.cardContentColor
    } else {
        ColorContrast.ensureMinContrast(
            colorScheme.onSurface,
            contrastBg,
            ColorContrast.WCAG_AA_TEXT,
        )
    }
    val defaultBorder = when (role) {
        ThemedSurfaceRole.PANEL -> look.panelBorder
        ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.viewportOverlayBorder
        ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> look.cardBorder
    }
    val suppressCallerBorder = shouldSuppressSurfaceRoleBorder(
        look = look,
        role = role,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
        containerColor = resolvedContainer,
        allowSurfaceTreatment = allowSurfaceTreatment,
    )
    val effectiveBorder = if (suppressCallerBorder) {
        null
    } else {
        border?.let { stroke ->
            val solidColor = (stroke.brush as? SolidColor)?.value
            if (solidColor != null) {
                val clampedColor = look.resolveInteractiveBorderColor(
                    color = solidColor,
                    containerColor = contrastBg,
                    clampOpaque = true,
                )
                if (clampedColor != solidColor) BorderStroke(stroke.width, clampedColor) else stroke
            } else {
                stroke
            }
        } ?: borderColor?.let {
            look.borderStroke(
                color = it,
                containerColor = contrastBg,
                clampOpaque = true,
            )
        }
    }
    val resolvedBorder = effectiveBorder ?: if (useDefaultBorder) defaultBorder else null
    val resolvedTonalElevation = if (look.overlayShadowPolicy == ShadowPolicy.NONE) {
        0.dp
    } else {
        tonalElevation ?: elevation ?: when (role) {
            ThemedSurfaceRole.CARD, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.cardTonalElevation

            ThemedSurfaceRole.TILE -> if (
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                look.surfaceTreatment == SurfaceTreatment.GLOSS ||
                look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
            ) {
                look.cardTonalElevation
            } else {
                0.dp
            }

            ThemedSurfaceRole.BADGE -> 0.dp
        }
    }
    val resolvedShadowElevation = if (look.overlayShadowPolicy == ShadowPolicy.NONE) {
        0.dp
    } else {
        shadowElevation ?: elevation ?: when (role) {
            ThemedSurfaceRole.CARD, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.cardShadowElevation

            ThemedSurfaceRole.TILE -> if (
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                look.surfaceTreatment == SurfaceTreatment.GLOSS ||
                look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
            ) {
                look.cardShadowElevation
            } else {
                0.dp
            }

            ThemedSurfaceRole.BADGE -> 0.dp
        }
    }
    return ThemedSurfaceStyle(
        shape = resolvedShape,
        containerColor = resolvedContainer,
        contentColor = resolvedContent,
        border = resolvedBorder,
        tonalElevation = resolvedTonalElevation,
        shadowElevation = resolvedShadowElevation,
    )
}

internal fun bevelThicknessFor(look: ResolvedLook, layout: LayoutPack): Dp = when {
    look.retroControlBevel.enabled -> look.retroControlBevel.thickness
    LookResolver.isSharpBevel(layout) -> 2.dp
    else -> 1.5.dp
}

internal fun resolveThemedSurfaceTonalElevation(
    look: ResolvedLook,
    styleElevation: Dp = look.cardTonalElevation,
    tonalElevation: Dp? = null,
    useShaderBackdrop: Boolean = false,
): Dp = when {
    useShaderBackdrop -> 0.dp
    look.overlayShadowPolicy == ShadowPolicy.NONE -> 0.dp
    else -> tonalElevation ?: styleElevation
}

internal fun resolveThemedSurfaceShadowElevation(
    look: ResolvedLook,
    styleElevation: Dp = look.cardShadowElevation,
    shadowElevation: Dp? = null,
    useShaderBackdrop: Boolean = false,
): Dp = when {
    useShaderBackdrop -> 0.dp
    look.overlayShadowPolicy == ShadowPolicy.NONE -> 0.dp
    else -> shadowElevation ?: styleElevation
}

@Immutable
internal data class ThemedCardRuleStyle(
    val topRuleWidth: Dp,
    val bottomRuleWidth: Dp,
    val ruleColor: Color,
)

internal fun resolveThemedSurfaceRuleStyle(
    look: ResolvedLook,
    role: ThemedSurfaceRole,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    borderColor: Color?,
    containerColor: Color? = null,
    colorScheme: ColorScheme? = null,
    allowRuleBorderRouting: Boolean = true,
): ThemedCardRuleStyle {
    val routeExplicitBorder = shouldRouteExplicitCardBorderToRule(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    if (
        role != ThemedSurfaceRole.CARD ||
        !useDefaultBorder ||
        (border != null && !routeExplicitBorder) ||
        (border == null && borderColor != null && !allowRuleBorderRouting)
    ) {
        return ThemedCardRuleStyle(
            topRuleWidth = 0.dp,
            bottomRuleWidth = 0.dp,
            ruleColor = Color.Transparent,
        )
    }
    val topWidth = look.cardTopRuleWidth
    val bottomWidth = look.cardBottomRuleWidth
    if (topWidth <= 0.dp && bottomWidth <= 0.dp) {
        return ThemedCardRuleStyle(
            topRuleWidth = 0.dp,
            bottomRuleWidth = 0.dp,
            ruleColor = Color.Transparent,
        )
    }
    val contrastBg = when {
        containerColor == null || containerColor == Color.Transparent -> look.cardContrastSurface
        containerColor.alpha < 1f && colorScheme != null -> containerColor.compositeOver(colorScheme.surface)
        else -> containerColor
    }
    val routedBorderColor = if (routeExplicitBorder) (border?.brush as? SolidColor)?.value else null
    val tintColor = routedBorderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?: borderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
    val resolvedRuleColor = tintColor
        ?.let { ColorContrast.ensureMinContrast(it, contrastBg, ColorContrast.WCAG_AA_CHROME) }
        ?: look.headerDividerColor
    return ThemedCardRuleStyle(
        topRuleWidth = topWidth,
        bottomRuleWidth = bottomWidth,
        ruleColor = resolvedRuleColor,
    )
}

internal fun resolveThemedCardRuleStyle(
    look: ResolvedLook,
    accentBarColor: Color?,
    containerColor: Color? = null,
    colorScheme: ColorScheme? = null,
    useDefaultBorder: Boolean = true,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    allowRuleBorderRouting: Boolean = true,
): ThemedCardRuleStyle {
    val routeExplicitBorder = shouldRouteExplicitCardBorderToRule(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    if (
        !useDefaultBorder ||
        (border != null && !routeExplicitBorder) ||
        (border == null && borderColor != null && !allowRuleBorderRouting)
    ) {
        return ThemedCardRuleStyle(
            topRuleWidth = 0.dp,
            bottomRuleWidth = 0.dp,
            ruleColor = Color.Transparent,
        )
    }
    val topWidth = look.cardTopRuleWidth
    val bottomWidth = look.cardBottomRuleWidth
    if (topWidth <= 0.dp && bottomWidth <= 0.dp) {
        return ThemedCardRuleStyle(
            topRuleWidth = 0.dp,
            bottomRuleWidth = 0.dp,
            ruleColor = Color.Transparent,
        )
    }
    val contrastBg = when {
        containerColor == null || containerColor == Color.Transparent -> look.cardContrastSurface
        containerColor.alpha < 1f && colorScheme != null -> containerColor.compositeOver(colorScheme.surface)
        else -> containerColor
    }
    val routedBorderColor = if (routeExplicitBorder) (border?.brush as? SolidColor)?.value else null
    val tintColor = accentBarColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?: routedBorderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?: borderColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
    val resolvedRuleColor = tintColor
        ?.let { ColorContrast.ensureMinContrast(it, contrastBg, ColorContrast.WCAG_AA_CHROME) }
        ?: look.headerDividerColor
    return ThemedCardRuleStyle(
        topRuleWidth = topWidth,
        bottomRuleWidth = bottomWidth,
        ruleColor = resolvedRuleColor,
    )
}

internal fun Modifier.drawTopHairlineRule(
    width: Dp,
    color: Color,
): Modifier = if (width > 0.dp && color != Color.Transparent && color != Color.Unspecified) {
    drawWithContent {
        drawContent()
        val rulePx = width.toPx()
        if (rulePx > 0f) {
            drawRect(
                color = color,
                topLeft = Offset.Zero,
                size = Size(size.width, rulePx),
            )
        }
    }
} else {
    this
}

internal fun resolveThemedCardContentPadding(
    look: ResolvedLook,
    contentPadding: PaddingValues?,
    containerColor: Color = look.cardSurface,
): PaddingValues {
    if (contentPadding != null) return contentPadding
    val defaultPadding = look.densityTokens.cardContentPadding
    return when (look.look.card) {
        CardStyle.RULE -> if (containerColor == Color.Transparent || containerColor.alpha == 0f) {
            PaddingValues(
                start = 2.dp,
                top = defaultPadding.calculateTopPadding(),
                end = 2.dp,
                bottom = defaultPadding.calculateBottomPadding(),
            )
        } else {
            defaultPadding
        }

        CardStyle.QUIET -> if (containerColor == Color.Transparent || containerColor.alpha == 0f) {
            PaddingValues(
                start = 0.dp,
                top = 4.dp,
                end = 0.dp,
                bottom = defaultPadding.calculateBottomPadding(),
            )
        } else {
            defaultPadding
        }

        else -> defaultPadding
    }
}

internal fun calibrateFrostedControlLook(
    look: ResolvedLook,
    frostedSpec: FrostedSurfaceTreatmentSpec,
    colorScheme: ColorScheme,
): ResolvedLook {
    val calibratedControlTrackOn = frostedSpec.primary
    val calibratedControlThumbOn = ColorContrast.bestOnColor(
        container = calibratedControlTrackOn,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.background,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val calibratedControlBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.outline,
        backgrounds = frostedSpec.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return if (
        calibratedControlTrackOn != look.controlTrackOn ||
        calibratedControlThumbOn != look.controlThumbOn ||
        calibratedControlBorder != look.controlBorder
    ) {
        look.copy(
            controlTrackOn = calibratedControlTrackOn,
            controlThumbOn = calibratedControlThumbOn,
            controlBorder = calibratedControlBorder,
        )
    } else {
        look
    }
}

@Composable
internal fun FrostedSurfaceContentTheme(
    frostedSpec: FrostedSurfaceTreatmentSpec?,
    colorScheme: ColorScheme,
    content: @Composable () -> Unit,
) {
    if (frostedSpec == null) {
        content()
        return
    }
    val look = LocalLinkpointLook.current
    val calibratedLook = calibrateFrostedControlLook(
        look = look,
        frostedSpec = frostedSpec,
        colorScheme = colorScheme,
    )
    val needsColorSchemeOverride =
        frostedSpec.onSurface != colorScheme.onSurface ||
            frostedSpec.onSurfaceVariant != colorScheme.onSurfaceVariant ||
            frostedSpec.primary != colorScheme.primary ||
            frostedSpec.secondary != colorScheme.secondary ||
            frostedSpec.tertiary != colorScheme.tertiary ||
            frostedSpec.error != colorScheme.error
    val needsLookOverride = calibratedLook != look

    if (needsColorSchemeOverride) {
        val calibratedColorScheme = colorScheme.copy(
            primary = frostedSpec.primary,
            secondary = frostedSpec.secondary,
            tertiary = frostedSpec.tertiary,
            error = frostedSpec.error,
            onSurface = frostedSpec.onSurface,
            onSurfaceVariant = frostedSpec.onSurfaceVariant,
        )
        MaterialTheme(colorScheme = calibratedColorScheme) {
            CompositionLocalProvider(
                LocalLinkpointColorScheme provides calibratedColorScheme,
                LocalLinkpointLook provides calibratedLook,
            ) {
                content()
            }
        }
    } else if (needsLookOverride) {
        CompositionLocalProvider(LocalLinkpointLook provides calibratedLook) {
            content()
        }
    } else {
        content()
    }
}

/**
 * Shared frosted backdrop host scope for chrome containers (navigation bars, dialogs, HUD
 * overlays, standalone tool panels, dropdown menus, and login cards) that paint a frosted glass
 * shader outside [ThemedSurface]/[ThemedCard].
 *
 * When [active] is `true`, [LocalGlassEffectsEnabled] is enabled, and the active look uses
 * [SurfaceTreatment.FROSTED], resolves a [FrostedSurfaceTreatmentSpec] via
 * [resolveFrostedSurfaceTreatment] and provides [LocalFrostedBackdropHost], calibrated
 * [LocalContentColor], and calibrated [MaterialTheme.colorScheme] / [LocalLinkpointColorScheme]
 * tokens so nested cards render inset containers instead of double-stacking frosted glass and all
 * 64 canonical palettes satisfy WCAG 2.2 AA (>= 4.5:1) foreground contrast.
 *
 * Acts as a pure pass-through when [active] is `false`, glass effects are disabled, or the active
 * layout pack does not use frosted backdrops.
 */
@Composable
internal fun FrostedBackdropScope(
    active: Boolean,
    containerTint: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    rawContentColor: Color = LocalContentColor.current,
    glassAlpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    refractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    content: @Composable () -> Unit,
) {
    val glassEnabled = LocalGlassEffectsEnabled.current
    val look = LocalLinkpointLook.current
    if (!active || !glassEnabled || look.surfaceTreatment != SurfaceTreatment.FROSTED) {
        content()
        return
    }
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val resolvedTint = if (containerTint == Color.Unspecified || containerTint == Color.Transparent) {
        cs.surfaceContainerHigh
    } else {
        containerTint
    }
    val frostedSpec = resolveFrostedSurfaceTreatment(
        resolvedContainer = resolvedTint,
        isLight = lp.isLight,
        colorScheme = cs,
        rawContentColor = rawContentColor,
        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
        overlayBlendMode = look.paletteOverlayBlendMode,
        alpha = glassAlpha,
        refractionStrength = refractionStrength,
    )
    FrostedSurfaceContentTheme(frostedSpec = frostedSpec, colorScheme = cs) {
        CompositionLocalProvider(
            LocalFrostedBackdropHost provides true,
            LocalContentColor provides frostedSpec.contentColor,
        ) {
            content()
        }
    }
}

internal data class ResolvedSurfaceCornerGeometry(
    val effectiveCornerRadius: Dp,
    val effectiveBottomCornerRadius: Dp,
    val asymmetricCornerRadii: SurfaceCornerRadii?,
)

internal fun resolveThemedSurfaceCornerGeometry(
    shape: Shape,
    role: ThemedSurfaceRole,
    layout: LayoutPack,
): ResolvedSurfaceCornerGeometry {
    val defaultCornerRadius = when {
        shape == RectangleShape -> 0.dp
        role == ThemedSurfaceRole.BADGE -> layout.cornerSmall
        role == ThemedSurfaceRole.PANEL || role == ThemedSurfaceRole.VIEWPORT_OVERLAY -> layout.cornerLarge
        else -> layout.cornerMedium
    }
    val asymmetricCornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val uniformCornerRadius = resolveThemedSurfaceUniformCornerRadius(shape) ?: defaultCornerRadius
    val effectiveCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.topStart, asymmetricCornerRadii.topEnd)
    } else {
        uniformCornerRadius
    }
    val effectiveBottomCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.bottomStart, asymmetricCornerRadii.bottomEnd)
    } else {
        uniformCornerRadius
    }
    return ResolvedSurfaceCornerGeometry(
        effectiveCornerRadius = effectiveCornerRadius,
        effectiveBottomCornerRadius = effectiveBottomCornerRadius,
        asymmetricCornerRadii = asymmetricCornerRadii,
    )
}

/**
 * Lightweight look-driven container primitive backed by [LocalLinkpointLook].
 *
 * Applies the active layout pack's semantic shape ([ThemedSurfaceRole]), default border,
 * elevation, WCAG-checked content color, and [SurfaceTreatment] (`BEVEL`, `GLOSS`, `FROSTED`)
 * without forcing `ColumnScope`, `fillMaxWidth()`, or card accent bars.
 */
@Composable
fun ThemedSurface(
    modifier: Modifier = Modifier,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    applySurfaceTreatment: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    allowSurfaceTreatment: Boolean = true,
    bevelRaised: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val effectiveSurfaceTreatment = applySurfaceTreatment && allowSurfaceTreatment
    val (style, surfacePolicy) = resolveThemedSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        role = role,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = effectiveSurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        inFrostedHost = inFrostedHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
    )
    val cornerGeometry = resolveThemedSurfaceCornerGeometry(
        shape = style.shape,
        role = role,
        layout = layout,
    )
    val asymmetricCornerRadii = cornerGeometry.asymmetricCornerRadii
    val effectiveCornerRadius = cornerGeometry.effectiveCornerRadius
    val effectiveBottomCornerRadius = cornerGeometry.effectiveBottomCornerRadius
    val ruleStyle = resolveThemedSurfaceRuleStyle(
        look = look,
        role = role,
        useDefaultBorder = useDefaultBorder,
        border = border,
        borderColor = borderColor,
        containerColor = style.containerColor,
        colorScheme = cs,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    val ruleDecorationModifier = if (ruleStyle.topRuleWidth > 0.dp || ruleStyle.bottomRuleWidth > 0.dp) {
        Modifier.drawWithContent {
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
        Modifier
    }

    val becomesFrostedHost = effectiveSurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val effectiveContentColor = if (contentColor == null && (becomesFrostedHost || nestedInFrostedHost)) {
        look.liquidGlassForeground
    } else {
        style.contentColor
    }
    val highContrast = LocalHighContrastEnabled.current
    val resolvedTreatmentContainer = resolveThemedClickableSurfaceColors(
        enabled = enabled,
        color = style.containerColor,
        contentColor = effectiveContentColor,
        border = null,
        highContrast = highContrast,
        surfaceColor = cs.surface,
    ).containerColor
    val frostedSurfaceSpec = if (
        becomesFrostedHost &&
        resolvedTreatmentContainer != Color.Transparent
    ) {
        resolveFrostedSurfaceTreatment(
            resolvedContainer = resolvedTreatmentContainer,
            isLight = lp.isLight,
            colorScheme = cs,
            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
            rawContentColor = effectiveContentColor,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
        )
    } else {
        null
    }
    val resolvedSurfaceColors = resolveThemedClickableSurfaceColors(
        enabled = enabled,
        color = surfacePolicy.surfaceColor,
        contentColor = frostedSurfaceSpec?.contentColor ?: effectiveContentColor,
        border = surfacePolicy.surfaceBorder,
        highContrast = highContrast,
        surfaceColor = if (surfacePolicy.surfaceColor == Color.Transparent && resolvedTreatmentContainer != Color.Transparent) {
            resolvedTreatmentContainer
        } else {
            cs.surface
        },
    )
    val containerContrastColor = resolveThemedContainerContrastColor(
        containerColor = style.containerColor,
        colorScheme = cs,
    )

    Surface(
        modifier = modifier,
        shape = style.shape,
        color = resolvedSurfaceColors.containerColor,
        contentColor = resolvedSurfaceColors.contentColor,
        tonalElevation = surfacePolicy.tonalElevation,
        shadowElevation = surfacePolicy.shadowElevation,
        border = resolvedSurfaceColors.border,
    ) {
        val treatmentModifier = if (effectiveSurfaceTreatment && !nestedInFrostedHost) {
            Modifier.themedSurfaceTreatment(
                surfaceTreatment = look.surfaceTreatment,
                resolvedContainer = resolvedTreatmentContainer,
                isLight = lp.isLight,
                colorScheme = cs,
                cornerRadius = effectiveCornerRadius,
                bevelThickness = bevelThicknessFor(look, layout),
                glassEnabled = glassEnabled,
                useShaderBackdrop = surfacePolicy.useShaderBackdrop,
                frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
                frostedRimBorderWidth = surfacePolicy.frostedRimBorderWidth,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
                isSharpBevel = LookResolver.isSharpBevel(layout),
                bottomCornerRadius = effectiveBottomCornerRadius,
                drawRim = resolvedSurfaceColors.border == null,
                cornerRadii = asymmetricCornerRadii,
                doubleBevel = look.retroControlBevel.doubleBevel,
                bevelRaised = bevelRaised,
            )
        } else {
            Modifier
        }
        Box(
            modifier = treatmentModifier
                .then(ruleDecorationModifier)
                .padding(contentPadding),
            propagateMinConstraints = true,
        ) {
            FrostedSurfaceContentTheme(frostedSpec = frostedSurfaceSpec, colorScheme = cs) {
                if (becomesFrostedHost) {
                    CompositionLocalProvider(
                        LocalFrostedBackdropHost provides true,
                        LocalContentColor provides resolvedSurfaceColors.contentColor,
                        LocalThemedContainerContrastColor provides containerContrastColor,
                    ) {
                        content()
                    }
                } else {
                    CompositionLocalProvider(
                        LocalThemedContainerContrastColor provides containerContrastColor,
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/**
 * Clickable overload of [ThemedSurface] delegating to [ThemedClickableSurface] so interactive
 * surfaces automatically apply [resolveThemedClickableSurfaceColors] disabled dimming, focus rings,
 * and >= 48.dp touch targets.
 */
@Composable
fun ThemedSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: ThemedSurfaceRole = ThemedSurfaceRole.TILE,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    content: @Composable () -> Unit,
) {
    ThemedClickableSurface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        role = role,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        playInteractionSound = playInteractionSound,
        allowRuleBorderRouting = allowRuleBorderRouting,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        content = content,
    )
}

/**
 * Applies [Modifier.frutigerAeroGloss] (backed by [ThemedFrutigerAeroGlossElement]) to a themed
 * interactive control, extracting symmetric or asymmetric corner radii from [shape] with
 * [defaultCornerRadius] fallback, clipping to [shape] when [clipToShape] is `true`, and
 * coordinating outer rim rendering via [drawRim].
 */
internal fun Modifier.themedAeroGlossControl(
    tint: Color,
    shape: Shape,
    defaultCornerRadius: Dp = FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS,
    drawRim: Boolean = true,
    clipToShape: Boolean = true,
): Modifier {
    if (tint == Color.Transparent || tint.alpha <= 0f) return this
    val asymmetricCornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val uniformCornerRadius = resolveThemedSurfaceUniformCornerRadius(shape) ?: defaultCornerRadius
    val topCornerRadius = asymmetricCornerRadii?.let { maxOf(it.topStart, it.topEnd) }
        ?: uniformCornerRadius
    val bottomCornerRadius = asymmetricCornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
        ?: uniformCornerRadius
    val clipped = if (clipToShape && shape != RectangleShape) this.clip(shape) else this
    return clipped.frutigerAeroGloss(
        cornerRadius = topCornerRadius,
        tint = tint,
        bottomCornerRadius = bottomCornerRadius,
        drawRim = drawRim,
        cornerRadii = asymmetricCornerRadii,
    )
}

/**
 * Extracts explicit four-corner radii when [shape] is a [CornerBasedShape] with distinct
 * corners (e.g., top-rounded sheets with `0.dp` bottom corners or side sheets). Returns `null`
 * for symmetric shapes so callers keep their default uniform radius.
 */
internal fun resolveThemedSurfaceCornerRadii(shape: Shape): SurfaceCornerRadii? {
    if (shape !is CornerBasedShape) return null
    val probeDensity = Density(1f)
    val probeSize = Size(1000f, 1000f)
    val topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    if (topStart == topEnd && topEnd == bottomEnd && bottomEnd == bottomStart) return null
    return SurfaceCornerRadii(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    )
}

@Immutable
internal data class ThemedBorderSpec(
    val width: Dp,
    val color: Color,
    val shape: Shape,
)

internal fun resolveThemedBorderShape(
    look: ResolvedLook,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
): Shape = when (role) {
    ThemedSurfaceRole.CARD -> look.cardShape
    ThemedSurfaceRole.TILE -> look.tileShape
    ThemedSurfaceRole.BADGE -> look.badgeShape
    ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.panelShape
}

internal fun resolveThemedBorderSpec(
    look: ResolvedLook,
    color: Color? = null,
    width: Dp? = null,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
): ThemedBorderSpec {
    val suppressForRetroBevel = !allowOnRetroBevel && look.usesRetroBevelChrome()
    val resolvedColor = when {
        color != null -> look.resolveInteractiveBorderColor(
            color = color,
            enforceContrast = enforceContrast,
            containerColor = containerColor,
        )

        containerColor != null -> look.resolveInteractiveBorderColor(
            color = look.controlBorder,
            enforceContrast = enforceContrast,
            containerColor = containerColor,
            clampOpaque = true,
        )

        else -> look.controlBorder
    }
    return ThemedBorderSpec(
        width = if (suppressForRetroBevel) 0.dp else (width ?: look.controlBorderWidth),
        color = resolvedColor,
        shape = shape ?: resolveThemedBorderShape(look, role),
    )
}

/**
 * Draws a look-driven border reading [LocalLinkpointLook.current] border width
 * ([ResolvedLook.controlBorderWidth]), border color ([ResolvedLook.controlBorder]),
 * and semantic shape ([ThemedSurfaceRole]) unless explicitly overridden.
 * Active border colors are clamped to at least `3.0:1` against the look's default surfaces
 * and optional [containerColor] unless [enforceContrast] is `false` (for WCAG-exempt disabled
 * states).
 *
 * When [ResolvedLook.usesRetroBevelChrome] is true (Win95 Classic / Winamp Classic),
 * flat solid strokes are suppressed so 3D bevel frames remain unobstructed unless
 * [allowOnRetroBevel] is explicitly set to `true` for standalone non-beveled frames.
 */
@Composable
fun Modifier.themedBorder(
    color: Color? = null,
    width: Dp? = null,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
): Modifier {
    val spec = resolveThemedBorderSpec(
        look = LocalLinkpointLook.current,
        color = color,
        width = width,
        shape = shape,
        role = role,
        enforceContrast = enforceContrast,
        allowOnRetroBevel = allowOnRetroBevel,
        containerColor = containerColor,
    )
    return if (spec.width > 0.dp) {
        this.border(width = spec.width, color = spec.color, shape = spec.shape)
    } else {
        this
    }
}

/**
 * Draws a look-driven border using an explicit [BorderStroke] (for example from
 * [ResolvedLook.borderStroke] or [ResolvedLook.cardBorder]) and semantic shape
 * ([ThemedSurfaceRole]) unless [shape] is explicitly provided.
 * Active border colors are clamped to at least `3.0:1` against the look's default surfaces
 * and optional [containerColor] unless [enforceContrast] is `false` (for WCAG-exempt disabled
 * states).
 *
 * When [ResolvedLook.usesRetroBevelChrome] is true, flat solid strokes are suppressed
 * unless [allowOnRetroBevel] is `true` or [border] uses a non-solid brush.
 */
@Composable
fun Modifier.themedBorder(
    border: BorderStroke,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
): Modifier {
    val look = LocalLinkpointLook.current
    if (!allowOnRetroBevel && look.usesRetroBevelChrome() && border.brush is SolidColor) {
        return this
    }
    val resolvedShape = shape ?: resolveThemedBorderShape(look, role)
    val resolvedBorder = if (enforceContrast) {
        val solidColor = (border.brush as? SolidColor)?.value
        if (solidColor != null) {
            val clampedColor = look.resolveInteractiveBorderColor(
                color = solidColor,
                containerColor = containerColor,
            )
            if (clampedColor != solidColor) BorderStroke(border.width, clampedColor) else border
        } else {
            border
        }
    } else {
        border
    }
    return if (resolvedBorder.width > 0.dp) {
        this.border(border = resolvedBorder, shape = resolvedShape)
    } else {
        this
    }
}

/**
 * Extracts a uniform corner radius when [shape] is [RectangleShape], [CircleShape], or a
 * symmetric [CornerBasedShape]. Returns `null` for asymmetric [CornerBasedShape] instances
 * (handled by [resolveThemedSurfaceCornerRadii]) or arbitrary custom shapes so callers can fall
 * back to their layout role default.
 */
internal fun resolveThemedSurfaceUniformCornerRadius(shape: Shape): Dp? {
    if (shape == RectangleShape) return 0.dp
    if (shape == CircleShape) return 999.dp
    if (shape !is CornerBasedShape) return null
    val probeDensity = Density(1f)
    val probeSize = Size(1000f, 1000f)
    val topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    val bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp
    if (topStart != topEnd || topEnd != bottomEnd || bottomEnd != bottomStart) return null
    return topStart
}

/**
 * Semantic look-driven card surface reading [LocalLinkpointLook] for shape, surface color,
 * WCAG-verified content color, border, elevation, left accent bar (`CAP` / `FLAT`),
 * top hairline rule (`RULE`), and bottom hairline rule (`QUIET`).
 *
 * When [onClick] is supplied, guarantees >= 48dp touch target height and `Role.Button`
 * TalkBack semantics.
 */
@Composable
fun ThemedCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    accentBarColor: Color? = null,
    contentPadding: PaddingValues? = null,
    playInteractionSound: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val resolvedShape = shape ?: look.cardShape
    val resolvedContainer = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
    )
    val resolvedContentPadding = resolveThemedCardContentPadding(look, contentPadding, resolvedContainer)
    val surfacePolicy = resolveThemedCardSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        containerColor = containerColor,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowRuleBorderRouting = allowRuleBorderRouting,
        inFrostedHost = inFrostedHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
    )
    val becomesFrostedHost = look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val resolvedContent = contentColor ?: if (becomesFrostedHost || nestedInFrostedHost) {
        look.liquidGlassForeground
    } else {
        look.cardContentColor
    }
    val accentWidth = look.cardAccentBarWidth
    val resolvedAccentColor = resolveThemedCardAccentBarColor(
        look = look,
        accentBarColor = accentBarColor,
        useDefaultBorder = useDefaultBorder,
        border = border,
        borderColor = borderColor,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    val accentOutlineWidth = look.cardAccentOutlineWidth
    val resolvedAccentOutlineColor = when {
        accentOutlineWidth <= 0.dp || accentBarColor == null || accentBarColor == Color.Transparent -> Color.Transparent
        accentBarColor == Color.Unspecified -> look.cardAccentOutlineColor
        else -> accentBarColor
    }
    val ruleStyle = resolveThemedCardRuleStyle(
        look = look,
        accentBarColor = accentBarColor,
        containerColor = resolvedContainer,
        colorScheme = cs,
        useDefaultBorder = useDefaultBorder,
        border = border,
        borderColor = borderColor,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    val topRuleWidth = ruleStyle.topRuleWidth
    val bottomRuleWidth = ruleStyle.bottomRuleWidth
    val ruleColor = ruleStyle.ruleColor
    val decorationModifier = Modifier.drawWithContent {
        drawContent()
        if (accentWidth > 0.dp && resolvedAccentColor != Color.Transparent) {
            val barPx = accentWidth.toPx()
            val xOffset = if (layoutDirection == LayoutDirection.Rtl) size.width - barPx else 0f
            drawRect(
                color = resolvedAccentColor,
                topLeft = Offset(xOffset, 0f),
                size = Size(barPx, size.height),
            )
        }
        if (accentOutlineWidth > 0.dp && resolvedAccentOutlineColor != Color.Transparent) {
            val strokePx = accentOutlineWidth.toPx()
            val halfStroke = strokePx / 2f
            val insetWidth = (size.width - strokePx).coerceAtLeast(0f)
            val insetHeight = (size.height - strokePx).coerceAtLeast(0f)
            if (insetWidth > 0f && insetHeight > 0f) {
                val radiusPx = (layout.cornerMedium.toPx() - halfStroke).coerceAtLeast(0f)
                drawRoundRect(
                    color = resolvedAccentOutlineColor,
                    topLeft = Offset(halfStroke, halfStroke),
                    size = Size(insetWidth, insetHeight),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = strokePx),
                )
            }
        }
        if (topRuleWidth > 0.dp) {
            val rulePx = topRuleWidth.toPx()
            drawRect(
                color = ruleColor,
                topLeft = Offset.Zero,
                size = Size(size.width, rulePx),
            )
        }
        if (bottomRuleWidth > 0.dp) {
            val rulePx = bottomRuleWidth.toPx()
            drawRect(
                color = ruleColor,
                topLeft = Offset(0f, size.height - rulePx),
                size = Size(size.width, rulePx),
            )
        }
    }

    val asymmetricCornerRadii = resolveThemedSurfaceCornerRadii(resolvedShape)
    val uniformCornerRadius = resolveThemedSurfaceUniformCornerRadius(resolvedShape) ?: layout.cornerMedium
    val effectiveCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.topStart, asymmetricCornerRadii.topEnd)
    } else {
        uniformCornerRadius
    }
    val effectiveBottomCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.bottomStart, asymmetricCornerRadii.bottomEnd)
    } else {
        uniformCornerRadius
    }

    val frostedCardSpec = if (
        becomesFrostedHost &&
        resolvedContainer != Color.Transparent
    ) {
        resolveFrostedSurfaceTreatment(
            resolvedContainer = resolvedContainer,
            isLight = lp.isLight,
            colorScheme = cs,
            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
            rawContentColor = resolvedContent,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
        )
    } else {
        null
    }
    val effectiveCardContent = frostedCardSpec?.contentColor ?: resolvedContent
    val cardTreatmentModifier = if (!nestedInFrostedHost) {
        Modifier.themedSurfaceTreatment(
            surfaceTreatment = look.surfaceTreatment,
            resolvedContainer = resolvedContainer,
            isLight = lp.isLight,
            colorScheme = cs,
            cornerRadius = effectiveCornerRadius,
            bevelThickness = bevelThicknessFor(look, layout),
            glassEnabled = glassEnabled,
            useShaderBackdrop = surfacePolicy.useShaderBackdrop,
            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
            frostedRimBorderWidth = surfacePolicy.frostedRimBorderWidth,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
            isSharpBevel = LookResolver.isSharpBevel(layout),
            bottomCornerRadius = effectiveBottomCornerRadius,
            drawRim = surfacePolicy.surfaceBorder == null,
            doubleBevel = look.retroControlBevel.doubleBevel,
            cornerRadii = asymmetricCornerRadii,
        )
    } else {
        Modifier
    }

    val body: @Composable () -> Unit = {
        FrostedSurfaceContentTheme(frostedSpec = frostedCardSpec, colorScheme = cs) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(cardTreatmentModifier)
                    .then(decorationModifier)
                    .padding(start = accentWidth)
                    .padding(resolvedContentPadding),
            ) {
                if (becomesFrostedHost) {
                    CompositionLocalProvider(
                        LocalFrostedBackdropHost provides true,
                        LocalContentColor provides effectiveCardContent,
                    ) {
                        content()
                    }
                } else {
                    content()
                }
            }
        }
    }

    if (onClick != null) {
        val performUiAudio = rememberUiAudioPerformer()
        val interactionSource = remember { MutableInteractionSource() }
        CompositionLocalProvider(LocalFocusRingShape provides resolvedShape) {
            // ui-audio-primitive: ThemedClickableSurface wraps clickable Surface with UI audio
            Surface(
                onClick = {
                    if (playInteractionSound) {
                        performUiAudio(UiInteractionSound.BUTTON_TAP)
                    }
                    onClick()
                },
                modifier = modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .linkpointFocusRingIndicator(interactionSource)
                    .semantics { role = Role.Button },
                shape = resolvedShape,
                color = surfacePolicy.surfaceColor,
                contentColor = effectiveCardContent,
                tonalElevation = surfacePolicy.tonalElevation,
                shadowElevation = surfacePolicy.shadowElevation,
                border = surfacePolicy.surfaceBorder,
                interactionSource = interactionSource,
                content = {
                    CompositionLocalProvider(LocalFocusRingShape provides look.tileShape) {
                        body()
                    }
                },
            )
        }
    } else {
        Surface(
            modifier = modifier,
            shape = resolvedShape,
            color = surfacePolicy.surfaceColor,
            contentColor = effectiveCardContent,
            tonalElevation = surfacePolicy.tonalElevation,
            shadowElevation = surfacePolicy.shadowElevation,
            border = surfacePolicy.surfaceBorder,
            content = body,
        )
    }
}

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
    val layout = LocalLinkpointLayout.current
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = LocalHighContrastEnabled.current)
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
    val bevelPolarity = rememberRetroBevelPolarity(
        look = look,
        interactionSource = resolvedInteractionSource,
        selectedOrChecked = checked == true || activeContainer,
    )
    val isSkeuomorphPressed = if (isSkeuomorphBevel) {
        resolvedInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val hasVisibleContainer = containerStyle.containerColor != Color.Transparent || containerStyle.borderColor != null
    val sizedModifier = modifier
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
        .linkpointFocusRingIndicator(resolvedInteractionSource, shape = buttonShape)
        .then(
            if (containerStyle.containerColor != Color.Transparent) {
                Modifier
                    .clip(buttonShape)
                    .background(containerStyle.containerColor, buttonShape)
            } else {
                Modifier
            },
        )
        .then(
            if (isRetroBevel) {
                Modifier.retroBevelChrome(
                    look = look,
                    polarity = bevelPolarity,
                )
            } else if (containerStyle.borderColor != null) {
                Modifier.border(
                    1.dp,
                    containerStyle.borderColor,
                    buttonShape,
                )
            } else {
                Modifier
            },
        )
        .then(
            if (isSkeuomorphBevel && hasVisibleContainer) {
                Modifier
                    .clip(buttonShape)
                    .roundedTactileBevel(
                        cornerRadius = if (buttonShape == RectangleShape) 0.dp else layout.cornerSmall.coerceAtLeast(8.dp),
                        raised = !(checked == true || activeContainer || isSkeuomorphPressed),
                        drawRim = containerStyle.borderColor == null,
                    )
            } else {
                Modifier
            },
        )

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
                modifier = sizedModifier,
                enabled = enabled,
                colors = IconButtonDefaults.iconToggleButtonColors(
                    containerColor = Color.Transparent,
                    contentColor = containerStyle.contentColor,
                    disabledContainerColor = Color.Transparent,
                    disabledContentColor = resolvedDisabledContentColor,
                    checkedContainerColor = Color.Transparent,
                    checkedContentColor = containerStyle.contentColor,
                ),
                interactionSource = resolvedInteractionSource,
                content = content,
            )
        } else if (minSize < 40.dp) {
            val contentColor = if (enabled) containerStyle.contentColor else resolvedDisabledContentColor
            Box(
                modifier = sizedModifier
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
                modifier = sizedModifier,
                enabled = enabled,
                colors = baseColors.copy(
                    containerColor = Color.Transparent,
                    contentColor = containerStyle.contentColor,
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
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isRetroBevel = look.usesRetroBevelChrome()
    val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = LocalHighContrastEnabled.current)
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
    val bevelPolarity = rememberRetroBevelPolarity(
        look = look,
        interactionSource = resolvedInteractionSource,
        selectedOrChecked = active,
    )
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val useFrostedGlass = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val baseContainer = if (enabled) resolvedColors.containerColor else resolvedColors.disabledContainerColor
    val applyAquaGel = !isRetroBevel &&
        enabled &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN &&
        baseContainer.alpha > 0f
    val applyAeroGloss = !isRetroBevel &&
        enabled &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        baseContainer != Color.Transparent &&
        baseContainer.alpha > 0f
    val isPressed = if (isSkeuomorphBevel || applyAquaGel) {
        resolvedInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val aquaGelStyle = if (applyAquaGel) {
        resolveMacAquaButtonGelStyle(
            containerColor = baseContainer,
            primary = cs.primary,
            scrim = cs.scrim,
            specularHighlight = lp.specularHighlight,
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
    val frostedCornerRadius = if (shape == RectangleShape) 0.dp else layout.cornerLarge
    val frostedButtonSurface = if (useFrostedGlass && baseContainer != Color.Transparent) {
        resolveFrostedControlSurface(
            baseContainer = baseContainer,
            alpha = 0.80f,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rawBorderColor = cs.outlineVariant,
            look = look,
            highlight = lp.specularHighlight,
            isLight = lp.isLight,
        )
    } else {
        null
    }
    val frostedModifier = if (frostedButtonSurface != null) {
        Modifier
            .clip(shape)
            .liquidGlassSurface(
                tint = frostedButtonSurface.effectiveTint,
                accent = cs.primary,
                highlight = lp.specularHighlight,
                cornerRadius = frostedCornerRadius,
                isLight = frostedButtonSurface.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                glassEnabled = true,
                borderColor = frostedButtonSurface.rimBorderColor,
            )
    } else {
        Modifier
    }
    val aquaModifier = if (aquaGelStyle != null) {
        Modifier
            .clip(shape)
            .macAquaGel(
                base = aquaGelStyle.base,
                highlight = aquaGelStyle.highlight,
                cornerRadius = aquaGelStyle.cornerRadius,
            )
    } else {
        Modifier
    }
    val aeroGlossModifier = if (applyAeroGloss) {
        Modifier.themedAeroGlossControl(
            tint = baseContainer,
            shape = shape,
            defaultCornerRadius = layout.cornerLarge,
            drawRim = true,
        )
    } else {
        Modifier
    }
    val effectiveColors = when {
        isRetroBevel -> resolvedColors.copy(
            containerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
        )

        frostedButtonSurface != null -> resolvedColors.copy(
            containerColor = Color.Transparent,
            contentColor = frostedButtonSurface.calibrateForeground(resolvedColors.contentColor),
            disabledContainerColor = Color.Transparent,
        )

        applyAeroGloss -> resolvedColors.copy(
            containerColor = Color.Transparent,
        )

        aquaGelStyle != null -> resolvedColors.copy(
            containerColor = Color.Transparent,
            contentColor = aquaGelStyle.contentColor ?: resolvedColors.contentColor,
        )

        else -> resolvedColors
    }
    val retroBevelModifier = if (isRetroBevel) {
        Modifier
            .clip(shape)
            .then(
                if (baseContainer != Color.Transparent) {
                    Modifier.background(baseContainer, shape)
                } else {
                    Modifier
                },
            )
            .retroBevelChrome(
                look = look,
                polarity = bevelPolarity,
            )
    } else {
        Modifier
    }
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
        .then(frostedModifier)
        .then(aquaModifier)
        .then(aeroGlossModifier)
        .then(retroBevelModifier)
        .then(
            if (isSkeuomorphBevel && baseContainer != Color.Transparent) {
                Modifier
                    .clip(shape)
                    .roundedTactileBevel(
                        cornerRadius = if (shape == RectangleShape) 0.dp else layout.cornerSmall.coerceAtLeast(8.dp),
                        raised = !active && !isPressed,
                        drawRim = drawBevelRim,
                        enabled = enabled,
                    )
            } else {
                Modifier
            },
        )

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
            colors = effectiveColors,
            interactionSource = resolvedInteractionSource,
            content = content,
        )
    }
}

/**
 * Resolved container tokens applied by [ThemedDropdownMenu] and [ThemedExposedDropdownMenu].
 *
 * Consumes WCAG 2.2 AA contrast-verified [ResolvedLook] panel tokens so popup menus match
 * sharp, beveled, framed, tonal, and translucent layout packs instead of default Material 3 chrome.
 */
private val DEFAULT_ELEVATED_DROPDOWN_SHADOW = 4.dp

internal data class ThemedDropdownContainerStyle(
    val shape: Shape,
    val containerColor: Color,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
    val border: BorderStroke?,
    val surfaceTreatment: SurfaceTreatment = SurfaceTreatment.STANDARD,
    val showCrtBrackets: Boolean = false,
)

internal fun resolveThemedDropdownContainerStyle(look: ResolvedLook): ThemedDropdownContainerStyle {
    val shadowElevation = if (look.overlayShadowPolicy == ShadowPolicy.ELEVATED) {
        if (look.cardElevation > 0.dp) look.cardElevation else DEFAULT_ELEVATED_DROPDOWN_SHADOW
    } else {
        0.dp
    }
    val border = if (LookResolver.toolPanelChromeFor(look.navChrome).frameOwnsOuterBorder) {
        null
    } else {
        look.panelBorder
            ?: look.viewportOverlayBorder
            ?: if (look.look.card == CardStyle.CAP) {
                val rawBorderColor = if (look.cardAccentBarColor != Color.Transparent) {
                    look.cardAccentBarColor
                } else {
                    look.outlinedButtonBorder
                }
                val contrastBorderColor = ColorContrast.ensureMinContrast(
                    rawBorderColor,
                    look.viewportOverlaySurface,
                    ColorContrast.WCAG_AA_CHROME,
                )
                look.borderStroke(color = contrastBorderColor, width = look.lcars.hudSurfaceBorderWidth)
            } else {
                null
            }
    }
    val containerColor = if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        look.viewportOverlaySurface.copy(alpha = 1f)
    } else {
        look.viewportOverlaySurface
    }
    return ThemedDropdownContainerStyle(
        shape = look.panelShape,
        containerColor = containerColor,
        tonalElevation = 0.dp,
        shadowElevation = shadowElevation,
        border = border,
        surfaceTreatment = look.surfaceTreatment,
        showCrtBrackets = look.look.card == CardStyle.CRT,
    )
}

internal fun resolveThemedDropdownSurfacePolicy(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    containerColor: Color = resolveThemedDropdownContainerStyle(look).containerColor,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp? = null,
    border: BorderStroke? = null,
    useDefaultBorder: Boolean = border == null,
): Pair<ThemedDropdownContainerStyle, ThemedSurfaceBackdropPolicy> {
    val style = resolveThemedDropdownContainerStyle(look)
    val policy = resolveThemedSurfaceBackdropPolicy(
        surfaceTreatment = style.surfaceTreatment,
        colorScheme = colorScheme,
        glassEnabled = glassEnabled,
        resolvedContainerColor = containerColor,
        defaultBorder = style.border,
        callerBorder = border,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation ?: style.shadowElevation,
        isSharpBevel = LookResolver.isSharpBevel(look),
    )
    return style to policy
}

internal fun resolveThemedDropdownCornerRadius(
    shape: Shape,
    layout: LayoutPack,
): Dp {
    val defaultCornerRadius = if (layout.cornerLarge > 0.dp) layout.cornerLarge else 12.dp
    return resolveThemedSurfaceUniformCornerRadius(shape) ?: defaultCornerRadius
}

@Composable
internal fun Modifier.themedDropdownSurfaceTreatment(
    style: ThemedDropdownContainerStyle,
    containerColor: Color,
    surfacePolicy: ThemedSurfaceBackdropPolicy,
    shape: Shape,
): Modifier {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val asymmetricCornerRadii = resolveThemedSurfaceCornerRadii(shape)
    val uniformCornerRadius = resolveThemedDropdownCornerRadius(shape, layout)
    val effectiveCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.topStart, asymmetricCornerRadii.topEnd)
    } else {
        uniformCornerRadius
    }
    val effectiveBottomCornerRadius = if (asymmetricCornerRadii != null) {
        maxOf(asymmetricCornerRadii.bottomStart, asymmetricCornerRadii.bottomEnd)
    } else {
        uniformCornerRadius
    }
    val treatmentModifier = Modifier.themedSurfaceTreatment(
        surfaceTreatment = style.surfaceTreatment,
        resolvedContainer = containerColor,
        isLight = lp.isLight,
        colorScheme = cs,
        cornerRadius = effectiveCornerRadius,
        bevelThickness = bevelThicknessFor(look, layout),
        glassEnabled = glassEnabled,
        useShaderBackdrop = surfacePolicy.useShaderBackdrop,
        frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
        frostedRimBorderWidth = surfacePolicy.frostedRimBorderWidth,
        overlayColor = look.paletteOverlayColor,
        overlayOpacity = look.paletteOverlayOpacity,
        overlayBlendMode = look.paletteOverlayBlendMode,
        isSharpBevel = LookResolver.isSharpBevel(layout),
        bottomCornerRadius = effectiveBottomCornerRadius,
        drawRim = surfacePolicy.surfaceBorder == null,
        cornerRadii = asymmetricCornerRadii,
        doubleBevel = look.retroControlBevel.doubleBevel,
    )
    val decorated = treatmentModifier.rememberChromeSurfaceFrame(
        pack = layout,
        colorScheme = cs,
        containerColor = containerColor,
        accentColor = cs.primary,
        chamferSize = 8.dp,
        cornerRadius = effectiveCornerRadius,
        bottomCornerRadius = effectiveBottomCornerRadius,
        cornerRadii = asymmetricCornerRadii,
        includePipBoyBrackets = style.showCrtBrackets,
        includeCyberpunkCornerTicks = true,
        highContrast = look.highContrast,
    )
    return this.then(decorated)
}

/**
 * Shared `onPreviewKeyEvent` handler for popup/dropdown windows ([ThemedDropdownMenu],
 * [ThemedPopup], and [ThemedExposedDropdownMenu]) that forwards hardware soft keys to
 * [SoftKeyHost] before exiting active D-pad capture or handling Escape/Back dismissal.
 */
private fun Modifier.popupOverlayPreviewKeyEvent(
    softKeyRegistry: SoftKeyHost?,
    focusedView: android.view.View,
    dpadCaptureCoordinator: DpadCaptureCoordinator,
    canDismiss: Boolean,
    onDismiss: () -> Unit,
): Modifier = onPreviewKeyEvent { keyEvent ->
    if (
        softKeyRegistry?.dispatchComposeKeyEvent(
            keyEvent,
            focusedView = focusedView,
            ignoreTextInputLock = true,
        ) == true
    ) {
        true
    } else if (
        isDpadCaptureExitKey(keyEvent.key, keyEvent.type) &&
        dpadCaptureCoordinator.tryExitActiveCapture()
    ) {
        true
    } else if (shouldDismissOverlayOnKeyEvent(keyEvent.key, keyEvent.type, canDismiss)) {
        onDismiss()
        true
    } else {
        false
    }
}

/**
 * Shared soft-key registration and [LocalDpadCaptureCoordinator] provider for popup windows so
 * hardware soft keys close only the active popup and restore the parent bar on dismissal.
 */
@Composable
private fun PopupOverlaySoftKeyHost(
    enabled: Boolean,
    canDismiss: Boolean,
    dpadCaptureCoordinator: DpadCaptureCoordinator,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val selectSoftKeyLabel = stringResource(R.string.shell_soft_key_select)
    val closeSoftKeyLabel = stringResource(R.string.shell_soft_key_close)
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = if (canDismiss) {
            SoftKeyAction(
                label = closeSoftKeyLabel,
                sound = null,
                onInvoke = onDismiss,
            )
        } else {
            null
        },
        enabled = enabled,
    )
    CompositionLocalProvider(LocalDpadCaptureCoordinator provides dpadCaptureCoordinator) {
        content()
    }
}

/**
 * Look-driven wrapper around Material 3 [DropdownMenu].
 *
 * Defaults [shape], [containerColor], [border], [tonalElevation], and [shadowElevation] from
 * [LocalLinkpointLook] so popup menus inherit the active layout pack's corner profile,
 * contrast-verified border, surface color, active [SurfaceTreatment], and pack-conditional shadow.
 */
@Composable
fun ThemedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = LocalLinkpointLook.current.panelShape,
    containerColor: Color = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).containerColor,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).shadowElevation,
    border: BorderStroke? = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).border,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val defaultStyle = resolveThemedDropdownContainerStyle(look)
    val (style, surfacePolicy) = resolveThemedDropdownSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        containerColor = containerColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border?.takeUnless { it == defaultStyle.border },
        useDefaultBorder = border == defaultStyle.border,
    )
    val surfaceModifier = Modifier.themedDropdownSurfaceTreatment(
        style = style,
        containerColor = containerColor,
        surfacePolicy = surfacePolicy,
        shape = shape,
    )
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = expanded,
        canDismiss = expanded,
        lifecycleKey = expanded,
        autoEmitOpen = false,
    )
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val handleDismissRequest: () -> Unit = {
        transitionAudio.emitCloseOnce()
        currentOnDismissRequest()
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    // ui-audio-primitive: ThemedDropdownMenu wraps Material3 DropdownMenu with menu audio
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismissRequest()
            }
        },
        modifier = modifier.then(surfaceModifier),
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = shape,
        containerColor = surfacePolicy.surfaceColor,
        tonalElevation = surfacePolicy.tonalElevation,
        shadowElevation = surfacePolicy.shadowElevation,
        border = surfacePolicy.surfaceBorder,
    ) {
        val popupView = LocalView.current
        PopupOverlaySoftKeyHost(
            enabled = expanded,
            canDismiss = properties.dismissOnBackPress,
            dpadCaptureCoordinator = dpadCaptureCoordinator,
            onDismiss = handleDismissRequest,
        ) {
            FrostedBackdropScope(
                active = surfacePolicy.useShaderBackdrop && look.surfaceTreatment == SurfaceTreatment.FROSTED,
                containerTint = containerColor,
                rawContentColor = cs.onSurface,
                glassAlpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            ) {
                Column(
                    modifier = Modifier.popupOverlayPreviewKeyEvent(
                        softKeyRegistry = softKeyRegistry,
                        focusedView = popupView,
                        dpadCaptureCoordinator = dpadCaptureCoordinator,
                        canDismiss = properties.dismissOnBackPress,
                        onDismiss = handleDismissRequest,
                    ),
                ) {
                    content()
                }
            }
        }
    }
}

/**
 * Scope exposed to [ThemedPopup] content so explicit close controls (such as a popover Done button)
 * can invoke the same one-shot close-audio and dismissal path as Escape, Back, or outside-tap.
 */
interface ThemedPopupScope {
    fun dismiss()
}

/**
 * Audio-wired wrapper around Compose [Popup] that integrates [rememberModalTransitionAudioController],
 * one-shot dismissal guards, [ProvideModalTransitionAudioScope], and Escape/Back dismissal,
 * mirroring [ThemedDropdownMenu].
 *
 * Set [autoEmitOpen] to `true` for standalone popovers that own their open cue
 * ([UiInteractionSound.DRAWER_OPEN]), or keep `false` when the trigger button already plays its
 * own tap cue.
 */
@Composable
fun ThemedPopup(
    onDismissRequest: () -> Unit,
    alignment: Alignment = Alignment.TopStart,
    offset: IntOffset = IntOffset(0, 0),
    properties: PopupProperties = PopupProperties(focusable = true),
    playTransitionSound: Boolean = true,
    autoEmitOpen: Boolean = false,
    lifecycleKey: Any? = Unit,
    content: @Composable ThemedPopupScope.() -> Unit,
) {
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = playTransitionSound,
        canDismiss = properties.dismissOnBackPress || properties.dismissOnClickOutside,
        lifecycleKey = lifecycleKey,
        autoEmitOpen = autoEmitOpen,
    )
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    var dismissDispatched by remember(lifecycleKey) { mutableStateOf(false) }
    val handleDismissRequest: () -> Unit = {
        if (!dismissDispatched) {
            dismissDispatched = true
            transitionAudio.emitCloseOnce()
            currentOnDismissRequest()
        }
    }
    val currentHandleDismiss by rememberUpdatedState(handleDismissRequest)
    val popupScope = remember {
        object : ThemedPopupScope {
            override fun dismiss() {
                currentHandleDismiss()
            }
        }
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    // ui-audio-primitive: ThemedPopup wraps Compose Popup with overlay audio
    Popup(
        alignment = alignment,
        offset = offset,
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismissRequest()
            }
        },
        properties = properties,
    ) {
        val popupView = LocalView.current
        PopupOverlaySoftKeyHost(
            enabled = true,
            canDismiss = properties.dismissOnBackPress,
            dpadCaptureCoordinator = dpadCaptureCoordinator,
            onDismiss = handleDismissRequest,
        ) {
            Box(
                modifier = Modifier.popupOverlayPreviewKeyEvent(
                    softKeyRegistry = softKeyRegistry,
                    focusedView = popupView,
                    dpadCaptureCoordinator = dpadCaptureCoordinator,
                    canDismiss = properties.dismissOnBackPress,
                    onDismiss = handleDismissRequest,
                ),
            ) {
                ProvideModalTransitionAudioScope(transitionAudio) {
                    popupScope.content()
                }
            }
        }
    }
}

/**
 * Audio-aware wrapper around Material 3 [ExposedDropdownMenuBox].
 *
 * Emits [UiInteractionSound.DRAWER_OPEN] when expanding the menu so exposed dropdown triggers
 * emit consistent interface audio alongside [ThemedExposedDropdownMenu] and
 * [ThemedDropdownMenuItem].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedExposedDropdownMenuBox(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    playInteractionSound: Boolean = true,
    content: @Composable ExposedDropdownMenuBoxScope.() -> Unit,
) {
    val performUiAudio = rememberUiAudioPerformer()
    val currentExpanded by rememberUpdatedState(expanded)
    val currentOnExpandedChange by rememberUpdatedState(onExpandedChange)
    // ui-audio-primitive: ThemedExposedDropdownMenuBox wraps Material3 ExposedDropdownMenuBox with menu audio
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { nextExpanded ->
            if (playInteractionSound && nextExpanded && !currentExpanded) {
                performUiAudio(UiInteractionSound.DRAWER_OPEN)
            }
            currentOnExpandedChange(nextExpanded)
        },
        modifier = modifier,
        content = content,
    )
}

/**
 * Look-driven wrapper around Material 3 [ExposedDropdownMenuBoxScope.ExposedDropdownMenu].
 *
 * Applies the same [LocalLinkpointLook] panel shape, surface, border, [SurfaceTreatment], and
 * elevation tokens as [ThemedDropdownMenu] so exposed dropdown popups match their styled trigger fields.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExposedDropdownMenuBoxScope.ThemedExposedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    matchTextFieldWidth: Boolean = true,
    shape: Shape = LocalLinkpointLook.current.panelShape,
    containerColor: Color = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).containerColor,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).shadowElevation,
    border: BorderStroke? = resolveThemedDropdownContainerStyle(LocalLinkpointLook.current).border,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val defaultStyle = resolveThemedDropdownContainerStyle(look)
    val (style, surfacePolicy) = resolveThemedDropdownSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        containerColor = containerColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border?.takeUnless { it == defaultStyle.border },
        useDefaultBorder = border == defaultStyle.border,
    )
    val surfaceModifier = Modifier.themedDropdownSurfaceTreatment(
        style = style,
        containerColor = containerColor,
        surfacePolicy = surfacePolicy,
        shape = shape,
    )
    val transitionAudio = rememberModalTransitionAudioController(
        playTransitionSound = expanded,
        canDismiss = expanded,
        lifecycleKey = expanded,
        autoEmitOpen = false,
    )
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val handleDismissRequest: () -> Unit = {
        transitionAudio.emitCloseOnce()
        currentOnDismissRequest()
    }
    val softKeyRegistry = LocalSoftKeyRegistry.current
    val dpadCaptureCoordinator = remember { DpadCaptureCoordinator() }
    // ui-audio-primitive: ThemedExposedDropdownMenu wraps Material3 ExposedDropdownMenu with menu audio
    ExposedDropdownMenu(
        expanded = expanded,
        onDismissRequest = {
            if (!dpadCaptureCoordinator.tryExitActiveCapture()) {
                handleDismissRequest()
            }
        },
        modifier = modifier
            .semantics { testTagsAsResourceId = true }
            .then(surfaceModifier),
        scrollState = scrollState,
        matchTextFieldWidth = matchTextFieldWidth,
        shape = shape,
        containerColor = surfacePolicy.surfaceColor,
        tonalElevation = surfacePolicy.tonalElevation,
        shadowElevation = surfacePolicy.shadowElevation,
        border = surfacePolicy.surfaceBorder,
    ) {
        val popupView = LocalView.current
        PopupOverlaySoftKeyHost(
            enabled = expanded,
            canDismiss = true,
            dpadCaptureCoordinator = dpadCaptureCoordinator,
            onDismiss = handleDismissRequest,
        ) {
            FrostedBackdropScope(
                active = surfacePolicy.useShaderBackdrop && look.surfaceTreatment == SurfaceTreatment.FROSTED,
                containerTint = containerColor,
                rawContentColor = cs.onSurface,
                glassAlpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            ) {
                Column(
                    modifier = Modifier.popupOverlayPreviewKeyEvent(
                        softKeyRegistry = softKeyRegistry,
                        focusedView = popupView,
                        dpadCaptureCoordinator = dpadCaptureCoordinator,
                        canDismiss = true,
                        onDismiss = handleDismissRequest,
                    ),
                ) {
                    content()
                }
            }
        }
    }
}

/**
 * Focus-ring-aware wrapper around Material 3 [DropdownMenuItem].
 *
 * Wires a shared [MutableInteractionSource] into both [DropdownMenuItem] and
 * [Modifier.linkpointFocusRingIndicator] using the active look's [app.linkpoint.viewer.theme.ResolvedLook.tileShape]
 * while enforcing a >= 48.dp minimum height (WCAG 2.2 SC 2.4.7, 1.4.11, 2.4.13, 2.5.8).
 * Optional [selected] and [stateDescription] expose selection or state semantics to assistive
 * technologies (WCAG 2.2 SC 4.1.2). When [selected] is `true`, applies a default themed selected
 * container tint and contrast-verified content colors from [ThemedControlStateTokens] while still
 * allowing callers to override [colors] or supply custom icons.
 */
@Composable
fun ThemedDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: MenuItemColors? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    selected: Boolean? = null,
    stateDescription: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = LocalHighContrastEnabled.current)
    val resolvedColors = colors ?: resolveThemedDropdownMenuItemColors(look, cs, selected, stateTokens)
    val resolvedContentPadding = contentPadding ?: look.densityTokens.menuItemContentPadding
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val stateSemantics = buildThemedButtonStateSemantics(
        selected = selected,
        stateDescription = stateDescription,
    )
    val sizedModifier = modifier
        .then(
            if (stateSemantics != null) {
                Modifier.semantics(properties = stateSemantics)
            } else {
                Modifier
            },
        )
        .defaultMinSize(minHeight = look.densityTokens.minTouchTarget)
        .minimumInteractiveComponentSize()
        .then(
            if (selected == true) {
                Modifier.background(stateTokens.dropdownSelectedContainerColor, look.tileShape)
            } else {
                Modifier
            },
        )
        .linkpointFocusRingIndicator(resolvedInteractionSource, shape = look.tileShape)

    CompositionLocalProvider(LocalFocusRingShape provides look.tileShape) {
        // ui-audio-primitive: ThemedDropdownMenuItem wraps Material3 DropdownMenuItem with UI audio
        DropdownMenuItem(
            text = text,
            onClick = {
                if (playInteractionSound) {
                    sound?.let(performUiAudio)
                }
                onClick()
            },
            modifier = sizedModifier,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            enabled = enabled,
            colors = resolvedColors,
            contentPadding = resolvedContentPadding,
            interactionSource = resolvedInteractionSource,
        )
    }
}

/**
 * Focus-ring-aware, look-driven wrapper around Material 3 clickable [Surface].
 *
 * Resolves shape, container/content colors, border, elevation, and backdrop policy through
 * [resolveThemedSurfacePolicy] (defaulting to [ThemedSurfaceRole.TILE]) and applies
 * [Modifier.themedSurfaceTreatment] for `BEVEL`, `GLOSS`, and `FROSTED` layout packs.
 * Wires a shared [MutableInteractionSource] into both clickable [Surface] and
 * [Modifier.linkpointFocusRingIndicator] while preserving disabled-state dimming,
 * >= 48.dp touch targets, and [LocalFocusRingShape] scoping (WCAG 2.2 SC 2.4.7, 1.4.11, 2.4.13).
 */
@Composable
fun ThemedClickableSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: ThemedSurfaceRole = ThemedSurfaceRole.TILE,
    shape: Shape? = null,
    color: Color? = null,
    contentColor: Color? = null,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    applySurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val (style, surfacePolicy) = resolveThemedSurfacePolicy(
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        role = role,
        shape = shape,
        containerColor = color,
        contentColor = contentColor,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = applySurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        inFrostedHost = inFrostedHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
    )
    val ruleStyle = resolveThemedSurfaceRuleStyle(
        look = look,
        role = role,
        useDefaultBorder = useDefaultBorder,
        border = border,
        borderColor = borderColor,
        containerColor = style.containerColor,
        colorScheme = cs,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    val ruleDecorationModifier = if (ruleStyle.topRuleWidth > 0.dp || ruleStyle.bottomRuleWidth > 0.dp) {
        Modifier.drawWithContent {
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
        Modifier
    }
    val becomesFrostedHost = applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val effectiveContentColor = if (contentColor == null && (becomesFrostedHost || nestedInFrostedHost)) {
        look.liquidGlassForeground
    } else {
        style.contentColor
    }
    val resolvedTreatmentContainer = resolveThemedClickableSurfaceColors(
        enabled = enabled,
        color = style.containerColor,
        contentColor = effectiveContentColor,
        border = null,
        highContrast = highContrast,
        surfaceColor = cs.surface,
    ).containerColor
    val frostedClickableSpec = if (
        !nestedInFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled &&
        resolvedTreatmentContainer != Color.Transparent &&
        (becomesFrostedHost || !applySurfaceTreatment)
    ) {
        resolveFrostedSurfaceTreatment(
            resolvedContainer = resolvedTreatmentContainer,
            isLight = lp.isLight,
            colorScheme = cs,
            frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
            rawContentColor = effectiveContentColor,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
        )
    } else {
        null
    }
    val resolvedSurfaceColors = resolveThemedClickableSurfaceColors(
        enabled = enabled,
        color = surfacePolicy.surfaceColor,
        contentColor = frostedClickableSpec?.contentColor ?: effectiveContentColor,
        border = surfacePolicy.surfaceBorder,
        highContrast = highContrast,
        surfaceColor = if (surfacePolicy.surfaceColor == Color.Transparent && resolvedTreatmentContainer != Color.Transparent) {
            resolvedTreatmentContainer
        } else {
            cs.surface
        },
    )
    val cornerGeometry = resolveThemedSurfaceCornerGeometry(
        shape = style.shape,
        role = role,
        layout = layout,
    )
    val drawInteractiveBorder = !look.retroControlBevel.enabled &&
        !look.usesRetroBevelChrome() &&
        !look.usesSkeuomorphTactileBevel()
    val sizedModifier = modifier
        .defaultMinSize(
            minWidth = look.densityTokens.minTouchTarget,
            minHeight = look.densityTokens.minTouchTarget,
        )
        .minimumInteractiveComponentSize()
        .themedInteractiveState(
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = style.shape,
            pointerIcon = PointerIcon.Hand,
            stateTokens = stateTokens,
            borderWidth = look.controlBorderWidth,
            drawBorder = drawInteractiveBorder,
        )
        .linkpointFocusRingIndicator(resolvedInteractionSource, shape = style.shape)

    CompositionLocalProvider(LocalFocusRingShape provides style.shape) {
        // ui-audio-primitive: ThemedClickableCard wraps clickable Surface with UI audio
        Surface(
            onClick = {
                if (playInteractionSound) {
                    performUiAudio(UiInteractionSound.BUTTON_TAP)
                }
                onClick()
            },
            modifier = sizedModifier,
            enabled = enabled,
            shape = style.shape,
            color = resolvedSurfaceColors.containerColor,
            contentColor = resolvedSurfaceColors.contentColor,
            tonalElevation = surfacePolicy.tonalElevation,
            shadowElevation = surfacePolicy.shadowElevation,
            border = resolvedSurfaceColors.border,
            interactionSource = resolvedInteractionSource,
            content = {
                val treatmentModifier = if (applySurfaceTreatment && !nestedInFrostedHost) {
                    Modifier.themedSurfaceTreatment(
                        surfaceTreatment = look.surfaceTreatment,
                        resolvedContainer = resolvedTreatmentContainer,
                        isLight = lp.isLight,
                        colorScheme = cs,
                        cornerRadius = cornerGeometry.effectiveCornerRadius,
                        bevelThickness = bevelThicknessFor(look, layout),
                        glassEnabled = glassEnabled,
                        useShaderBackdrop = surfacePolicy.useShaderBackdrop,
                        frostedRimBorderColor = surfacePolicy.frostedRimBorderColor,
                        frostedRimBorderWidth = surfacePolicy.frostedRimBorderWidth,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        isSharpBevel = LookResolver.isSharpBevel(layout),
                        bottomCornerRadius = cornerGeometry.effectiveBottomCornerRadius,
                        drawRim = resolvedSurfaceColors.border == null,
                        cornerRadii = cornerGeometry.asymmetricCornerRadii,
                        doubleBevel = look.retroControlBevel.doubleBevel,
                    )
                } else {
                    Modifier
                }
                Box(
                    modifier = treatmentModifier
                        .then(ruleDecorationModifier)
                        .then(if (contentPadding != null) Modifier.padding(contentPadding) else Modifier),
                    propagateMinConstraints = true,
                ) {
                    FrostedSurfaceContentTheme(frostedSpec = frostedClickableSpec, colorScheme = cs) {
                        if (becomesFrostedHost) {
                            CompositionLocalProvider(
                                LocalFrostedBackdropHost provides true,
                                LocalContentColor provides resolvedSurfaceColors.contentColor,
                                LocalFocusRingShape provides look.tileShape,
                            ) {
                                content()
                            }
                        } else {
                            CompositionLocalProvider(LocalFocusRingShape provides look.tileShape) {
                                content()
                            }
                        }
                    }
                }
            },
        )
    }
}

internal data class ThemedLinearProgressStyle(
    val strokeCap: StrokeCap,
    val gapSize: Dp?,
    val suppressStopIndicator: Boolean,
)

internal fun resolveThemedLinearProgressStyle(progressTrackShape: Shape): ThemedLinearProgressStyle = if (progressTrackShape == RectangleShape || progressTrackShape is CutCornerShape) {
    ThemedLinearProgressStyle(
        strokeCap = StrokeCap.Butt,
        gapSize = 0.dp,
        suppressStopIndicator = true,
    )
} else {
    ThemedLinearProgressStyle(
        strokeCap = ProgressIndicatorDefaults.LinearStrokeCap,
        gapSize = null,
        suppressStopIndicator = false,
    )
}

/**
 * Theme-adapted determinate linear progress indicator.
 *
 * When [ResolvedLook.retroControlBevel] is enabled (`NavChrome.WIN95_CLASSIC` /
 * `NavChrome.WINAMP_CLASSIC`), delegates to [SkinRetroLinearProgressIndicator] to render a sharp
 * sunken 3D bevel track with segmented rectangular blocks. Otherwise delegates to Material 3
 * [LinearProgressIndicator] styled with [ResolvedLook.progressTrackShape] and semantic color tokens,
 * using [StrokeCap.Butt], `0.dp` gap, and no circular stop indicator on sharp [RectangleShape] and
 * chamfered [CutCornerShape] tracks.
 */
@Composable
fun ThemedLinearProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    val look = LocalLinkpointLook.current
    if (look.retroControlBevel.enabled) {
        SkinRetroLinearProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )
    } else {
        val progressStyle = resolveThemedLinearProgressStyle(look.progressTrackShape)
        val gapSize = progressStyle.gapSize
        if (progressStyle.suppressStopIndicator && gapSize != null) {
            LinearProgressIndicator(
                progress = progress,
                modifier = modifier.clip(look.progressTrackShape),
                color = color,
                trackColor = trackColor,
                strokeCap = progressStyle.strokeCap,
                gapSize = gapSize,
                drawStopIndicator = {},
            )
        } else {
            LinearProgressIndicator(
                progress = progress,
                modifier = modifier.clip(look.progressTrackShape),
                color = color,
                trackColor = trackColor,
                strokeCap = progressStyle.strokeCap,
            )
        }
    }
}

/**
 * Theme-adapted indeterminate linear progress indicator.
 *
 * When [ResolvedLook.retroControlBevel] is enabled (`NavChrome.WIN95_CLASSIC` /
 * `NavChrome.WINAMP_CLASSIC`), delegates to [SkinRetroLinearProgressIndicator] to render a sharp
 * sunken 3D bevel track with stepped moving marquee blocks (respecting reduced motion). Otherwise
 * delegates to Material 3 [LinearProgressIndicator] styled with [ResolvedLook.progressTrackShape]
 * and semantic color tokens, using [StrokeCap.Butt] and `0.dp` gap on sharp [RectangleShape] and
 * chamfered [CutCornerShape] tracks.
 */
@Composable
fun ThemedLinearProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    val look = LocalLinkpointLook.current
    if (look.retroControlBevel.enabled) {
        SkinRetroLinearProgressIndicator(
            progress = null,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
        )
    } else {
        val progressStyle = resolveThemedLinearProgressStyle(look.progressTrackShape)
        val gapSize = progressStyle.gapSize
        if (gapSize != null) {
            LinearProgressIndicator(
                modifier = modifier.clip(look.progressTrackShape),
                color = color,
                trackColor = trackColor,
                strokeCap = progressStyle.strokeCap,
                gapSize = gapSize,
            )
        } else {
            LinearProgressIndicator(
                modifier = modifier.clip(look.progressTrackShape),
                color = color,
                trackColor = trackColor,
                strokeCap = progressStyle.strokeCap,
            )
        }
    }
}

/**
 * Theme-adapted indeterminate circular progress indicator for compact loading states.
 *
 * When [ResolvedLook.retroControlBevel] is enabled, renders inside a [circularSunkenBevel] well
 * with stepped retro segments via [SkinRetroCircularProgressIndicator]. Otherwise delegates to
 * Material 3 [CircularProgressIndicator] with semantic color tokens.
 */
@Composable
fun ThemedCircularProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    if (look.retroControlBevel.enabled) {
        SkinRetroCircularProgressIndicator(
            progress = null,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )
    } else {
        MaterialCircularProgressIndicator(
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )
    }
}

/**
 * Theme-adapted determinate circular progress indicator.
 *
 * When [ResolvedLook.retroControlBevel] is enabled, renders inside a [circularSunkenBevel] well
 * with stepped retro segments via [SkinRetroCircularProgressIndicator]. Otherwise delegates to
 * Material 3 [CircularProgressIndicator] with semantic color tokens.
 */
@Composable
fun ThemedCircularProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    if (look.retroControlBevel.enabled) {
        SkinRetroCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )
    } else {
        MaterialCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )
    }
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
        modifier = modifier,
        enabled = enabled,
        label = label,
        alwaysShowLabel = alwaysShowLabel,
        colors = colors,
        interactionSource = interactionSource,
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
        modifier = modifier,
        enabled = enabled,
        label = label,
        alwaysShowLabel = alwaysShowLabel,
        colors = colors,
        interactionSource = interactionSource,
    )
}
