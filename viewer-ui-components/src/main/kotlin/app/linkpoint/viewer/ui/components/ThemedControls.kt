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
import androidx.compose.foundation.shape.CutCornerShape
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
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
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

/**
 * Propagates the paired semantic contrast color from a colored [ThemedSurface], [ThemedCard], or
 * [ThemedClickableSurface] (`primaryContainer`, `secondaryContainer`, `tertiaryContainer`, or
 * `errorContainer`) or an opaque colored [PanelChromeHeader] (such as `HeadStyle.SWEEP`) to
 * descendant [ThemedButton] controls with [ThemedButtonVariant.OUTLINED],
 * [ThemedButtonVariant.PRIMARY], [ThemedButtonVariant.TONAL], or [ThemedButtonVariant.TEXT].
 * Standard surfaces reset this local to `null` so nested cards restore default surface calibration.
 */
val LocalThemedContainerContrastColor = compositionLocalOf<Color?> { null }

/**
 * Propagates the opaque host container background color paired with
 * [LocalThemedContainerContrastColor] so [ThemedButtonVariant.PRIMARY] and
 * [ThemedButtonVariant.TONAL] only adapt when their default fills collide with the host container
 * below [ResolvedLook.chromeFloor], and [ThemedButtonVariant.TEXT] verifies enabled and disabled
 * foreground contrast against the host background.
 */
val LocalThemedContainerBackgroundColor = compositionLocalOf<Color?> { null }

fun resolveThemedContainerContrastColor(
    containerColor: Color,
    colorScheme: ColorScheme,
): Color? = when (containerColor) {
    colorScheme.primaryContainer -> colorScheme.onPrimaryContainer
    colorScheme.secondaryContainer -> colorScheme.onSecondaryContainer
    colorScheme.tertiaryContainer -> colorScheme.onTertiaryContainer
    colorScheme.errorContainer -> colorScheme.onErrorContainer
    else -> null
}

@Immutable
data class MacAquaButtonGelStyle(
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
fun resolveMacAquaButtonGelStyle(
    containerColor: Color,
    primary: Color,
    scrim: Color,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
    foreground: Color? = null,
    alternateForeground: Color? = null,
    pressed: Boolean = false,
    cornerRadius: Dp = 999.dp,
): MacAquaButtonGelStyle {
    val effectiveContainer = if (policy.forceOpaqueContainer && containerColor != Color.Transparent) {
        containerColor.copy(alpha = 1f)
    } else {
        containerColor
    }
    val resolved = resolveMacAquaGelStyle(
        containerColor = effectiveContainer,
        primary = primary,
        scrim = scrim,
        specularHighlight = specularHighlight,
        foreground = foreground,
        alternateForeground = alternateForeground,
        minContrastRatio = policy.textFloor,
        pressed = pressed,
        cornerRadius = cornerRadius,
        allowSpecular = policy.allowGelSpecular,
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
fun resolveMacAquaControlCornerRadius(
    shape: Shape?,
    defaultShape: Shape,
    fallbackCornerRadius: Dp,
): Dp {
    if (shape == null || shape == defaultShape) return 999.dp
    return resolveThemedSurfaceUniformCornerRadius(shape) ?: fallbackCornerRadius
}

fun shouldSuppressThemedFilterChipBorder(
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
            raised = !isPressed,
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

fun resolveThemedContainerPrimaryButtonColors(
    containerContrastColor: Color,
    containerBackgroundColor: Color?,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
): Pair<Color, Color>? {
    val hostBg = containerBackgroundColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?.copy(alpha = 1f)
        ?: return null
    val defaultFill = look.primaryButtonContainer.copy(alpha = 1f)
    if (ColorContrast.contrastRatio(defaultFill, hostBg) >= look.chromeFloor) {
        return null
    }
    val adaptedContainer = ColorContrast.ensureMinContrast(
        fg = containerContrastColor.copy(alpha = 1f),
        bg = hostBg,
        minRatio = look.chromeFloor,
    )
    val textFloor = ColorContrast.textFloor(stateTokens.highContrast)
    val adaptedContent = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        ColorContrast.bestOnGlossedColor(
            base = adaptedContainer,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = hostBg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.bestOnColor(
            container = adaptedContainer,
            preferred = hostBg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    }
    return adaptedContainer to adaptedContent
}

fun resolveThemedContainerTextButtonColors(
    containerContrastColor: Color,
    containerBackgroundColor: Color?,
    stateTokens: ThemedControlStateTokens,
): Pair<Color, Color> {
    val hostBg = containerBackgroundColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?.copy(alpha = 1f)
    val enabledContent = if (hostBg != null) {
        ColorContrast.ensureMinContrast(
            fg = containerContrastColor.copy(alpha = 1f),
            bg = hostBg,
            minRatio = ColorContrast.textFloor(stateTokens.highContrast),
        )
    } else {
        containerContrastColor
    }
    val disabledContent = if (hostBg != null) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(enabledContent, hostBg, 0.32f),
            bg = hostBg,
            minRatio = ColorContrast.chromeFloor(stateTokens.highContrast),
        )
    } else {
        stateTokens.buttonTextDisabledContentColor
    }
    return enabledContent to disabledContent
}

fun resolveThemedContainerTonalButtonColors(
    containerContrastColor: Color,
    containerBackgroundColor: Color?,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
): Pair<Color, Color>? {
    val hostBg = containerBackgroundColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?.copy(alpha = 1f)
        ?: return null
    val defaultFill = if (look.tonalButtonContainer.alpha < 1f) {
        ColorContrast.compositeOver(look.tonalButtonContainer, hostBg)
    } else {
        look.tonalButtonContainer.copy(alpha = 1f)
    }
    if (ColorContrast.contrastRatio(defaultFill, hostBg) >= look.chromeFloor) {
        return null
    }
    val adaptedContainer = ColorContrast.ensureMinContrast(
        fg = containerContrastColor.copy(alpha = 1f),
        bg = hostBg,
        minRatio = look.chromeFloor,
    )
    val textFloor = ColorContrast.textFloor(stateTokens.highContrast)
    val adaptedContent = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        ColorContrast.bestOnGlossedColor(
            base = adaptedContainer,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = hostBg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.bestOnColor(
            container = adaptedContainer,
            preferred = hostBg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    }
    return adaptedContainer to adaptedContent
}

fun resolvePanelHeaderContainerContrastColor(style: PanelChromeStyle): Color? = if (
    !style.useMacAquaPinstripeHeader &&
    style.headerBackground != Color.Transparent &&
    style.headerBackground != Color.Unspecified &&
    style.headerBackground.alpha >= 1f
) {
    style.titleColor
} else {
    null
}

@Composable
fun ProvidePanelHeaderActionContrast(
    style: PanelChromeStyle,
    content: @Composable () -> Unit,
) {
    val headerContainerContrast = resolvePanelHeaderContainerContrastColor(style)
    val headerContainerBg = if (headerContainerContrast != null) style.headerBackground else null
    CompositionLocalProvider(
        LocalContentColor provides style.closeIconTint,
        LocalThemedContainerContrastColor provides headerContainerContrast,
        LocalThemedContainerBackgroundColor provides headerContainerBg,
        content = content,
    )
}

fun resolveThemedContainerOutlinedButtonColors(
    contentColor: Color,
    stateTokens: ThemedControlStateTokens,
    containerBackgroundColor: Color? = null,
): Pair<Color, Color> {
    val hostBg = containerBackgroundColor?.takeIf {
        it != Color.Transparent && it != Color.Unspecified && it.alpha >= 1f
    }?.copy(alpha = 1f)
    val disabledContent = if (hostBg != null) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(contentColor.copy(alpha = 1f), hostBg, 0.32f),
            bg = hostBg,
            minRatio = ColorContrast.chromeFloor(stateTokens.highContrast),
        )
    } else {
        stateTokens.buttonOutlinedDisabledContentColor
    }
    return contentColor to disabledContent
}

@Composable
fun themedContainerOutlinedButtonColors(
    contentColor: Color,
    look: ResolvedLook = LocalLinkpointLook.current,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
    ),
    containerBackgroundColor: Color? = LocalThemedContainerBackgroundColor.current,
): ButtonColors {
    val (enabledContent, disabledContent) = resolveThemedContainerOutlinedButtonColors(
        contentColor = contentColor,
        stateTokens = stateTokens,
        containerBackgroundColor = containerBackgroundColor,
    )
    return ButtonDefaults.outlinedButtonColors(
        containerColor = Color.Transparent,
        contentColor = enabledContent,
        disabledContainerColor = stateTokens.buttonOutlinedDisabledContainerColor,
        disabledContentColor = disabledContent,
    )
}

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

enum class ThemedIconButtonSurfaceKind {
    NONE,
    RETRO_BEVEL,
    FROSTED_STANDALONE_GLASS,
    FROSTED_NESTED_INSET,
    FROSTED_OPAQUE_FALLBACK,
    AQUA_PORCELAIN,
    GLOSS,
    SKEUOMORPH_BEVEL,
    STANDARD,
}

data class ThemedIconButtonSurfaceSpec(
    val kind: ThemedIconButtonSurfaceKind,
    val baseContainer: Color,
    val effectiveColors: IconButtonColors,
    val frostedButtonSurface: FrostedControlSurfaceSpec?,
    val nestedInsetFill: Color,
    val aquaGelStyle: MacAquaButtonGelStyle?,
    val applySkeuomorphBevel: Boolean,
)

/**
 * Pure, JVM-testable resolver for active and tonal icon button surface treatments (`FROSTED`
 * standalone glass, nested frosted inset, and opaque fallback; `GLOSS`; `AQUA_PORCELAIN`;
 * `RETRO_BEVEL`; `SKEUOMORPH_BEVEL`; and `STANDARD`) and calibrated foreground colors.
 */
fun resolveThemedIconButtonSurfaceSpec(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    colors: IconButtonColors,
    shape: Shape,
    cornerSmall: Dp,
    enabled: Boolean,
    isPressed: Boolean,
    glassEnabled: Boolean,
    frostedMode: FrostedControlSurfaceMode,
    specularHighlight: Color,
    isLight: Boolean,
    frostedBorderColor: Color = Color.Unspecified,
): ThemedIconButtonSurfaceSpec {
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val baseContainer = if (enabled) colors.containerColor else colors.disabledContainerColor
    val hasContainer = baseContainer != Color.Transparent
    val useFrostedGlass = frostedMode == FrostedControlSurfaceMode.STANDALONE_GLASS && hasContainer
    val useNestedFrostedInset = frostedMode == FrostedControlSurfaceMode.NESTED_INSET && hasContainer
    val applyAquaGel = !isRetroBevel &&
        enabled &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN &&
        hasContainer &&
        baseContainer.alpha > 0f
    val applyAeroGloss = !isRetroBevel &&
        enabled &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        hasContainer &&
        baseContainer.alpha > 0f
    val aquaGelStyle = if (applyAquaGel) {
        resolveMacAquaButtonGelStyle(
            containerColor = baseContainer,
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = specularHighlight,
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled),
            foreground = colors.contentColor,
            alternateForeground = colorScheme.onSurface,
            pressed = isPressed,
            cornerRadius = resolveMacAquaControlCornerRadius(
                shape = shape,
                defaultShape = look.buttonShape,
                fallbackCornerRadius = cornerSmall,
            ),
        )
    } else {
        null
    }
    val frostedButtonSurface = if (!isRetroBevel && useFrostedGlass) {
        resolveFrostedControlSurface(
            baseContainer = baseContainer,
            alpha = 0.80f,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rawBorderColor = resolveFrostedIconButtonBorderColor(
                frostedBorderColor = frostedBorderColor,
                colorScheme = colorScheme,
            ),
            look = look,
            highlight = specularHighlight,
            isLight = isLight,
        )
    } else {
        null
    }
    val nestedFrostedIconButton = !isRetroBevel && useNestedFrostedInset
    val nestedInsetFill = if (nestedFrostedIconButton) {
        resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = isLight)
    } else {
        Color.Unspecified
    }
    val isFrostedOpaqueFallback = !isRetroBevel &&
        hasContainer &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        !glassEnabled &&
        !useNestedFrostedInset
    val kind = when {
        !hasContainer -> ThemedIconButtonSurfaceKind.NONE
        isRetroBevel -> ThemedIconButtonSurfaceKind.RETRO_BEVEL
        frostedButtonSurface != null -> ThemedIconButtonSurfaceKind.FROSTED_STANDALONE_GLASS
        nestedFrostedIconButton -> ThemedIconButtonSurfaceKind.FROSTED_NESTED_INSET
        applyAeroGloss -> ThemedIconButtonSurfaceKind.GLOSS
        aquaGelStyle != null -> ThemedIconButtonSurfaceKind.AQUA_PORCELAIN
        isFrostedOpaqueFallback -> ThemedIconButtonSurfaceKind.FROSTED_OPAQUE_FALLBACK
        isSkeuomorphBevel -> ThemedIconButtonSurfaceKind.SKEUOMORPH_BEVEL
        else -> ThemedIconButtonSurfaceKind.STANDARD
    }
    val effectiveColors = when (kind) {
        ThemedIconButtonSurfaceKind.NONE -> colors

        ThemedIconButtonSurfaceKind.RETRO_BEVEL -> colors.copy(
            containerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
        )

        ThemedIconButtonSurfaceKind.FROSTED_STANDALONE_GLASS -> colors.copy(
            containerColor = Color.Transparent,
            contentColor = frostedButtonSurface!!.calibrateForeground(
                rawForeground = colors.contentColor,
                minRatio = look.textFloor,
            ),
            disabledContainerColor = Color.Transparent,
        )

        ThemedIconButtonSurfaceKind.FROSTED_NESTED_INSET -> colors.copy(
            containerColor = nestedInsetFill,
            contentColor = calibrateNestedFrostedForeground(
                rawForeground = colors.contentColor,
                look = look,
                colorScheme = colorScheme,
                isLight = isLight,
                insetColor = nestedInsetFill,
                minRatio = look.textFloor,
            ),
            disabledContainerColor = nestedInsetFill.copy(alpha = nestedInsetFill.alpha * 0.6f),
        )

        ThemedIconButtonSurfaceKind.GLOSS -> colors.copy(
            containerColor = Color.Transparent,
            contentColor = ColorContrast.bestOnGlossedColor(
                base = baseContainer,
                highlight = specularHighlight,
                preferred = colors.contentColor,
                alternate = colorScheme.onSurface,
                minRatio = look.textFloor,
            ),
        )

        ThemedIconButtonSurfaceKind.AQUA_PORCELAIN -> colors.copy(
            containerColor = Color.Transparent,
            contentColor = aquaGelStyle!!.contentColor ?: colors.contentColor,
        )

        ThemedIconButtonSurfaceKind.FROSTED_OPAQUE_FALLBACK -> colors.copy(
            containerColor = if (colors.containerColor != Color.Transparent && colors.containerColor.alpha > 0f) {
                colors.containerColor.copy(alpha = 1f)
            } else {
                colors.containerColor
            },
            disabledContainerColor = if (colors.disabledContainerColor != Color.Transparent && colors.disabledContainerColor.alpha > 0f) {
                colors.disabledContainerColor.copy(alpha = 1f)
            } else {
                colors.disabledContainerColor
            },
        )

        ThemedIconButtonSurfaceKind.SKEUOMORPH_BEVEL,
        ThemedIconButtonSurfaceKind.STANDARD,
        -> colors
    }
    return ThemedIconButtonSurfaceSpec(
        kind = kind,
        baseContainer = baseContainer,
        effectiveColors = effectiveColors,
        frostedButtonSurface = frostedButtonSurface,
        nestedInsetFill = nestedInsetFill,
        aquaGelStyle = aquaGelStyle,
        applySkeuomorphBevel = isSkeuomorphBevel && hasContainer,
    )
}

private data class ResolvedThemedIconButtonSurface(
    val modifier: Modifier,
    val effectiveColors: IconButtonColors,
)

@Composable
private fun rememberThemedIconButtonSurface(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    colors: IconButtonColors,
    shape: Shape,
    enabled: Boolean,
    active: Boolean,
    interactionSource: MutableInteractionSource,
    borderColor: Color?,
    borderWidth: Dp,
    frostedBorderColor: Color,
    drawBevelRim: Boolean,
    drawStandardBackgroundInModifier: Boolean,
): ResolvedThemedIconButtonSurface {
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val isRetroBevel = look.usesRetroBevelChrome()
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val frostedMode = rememberFrostedControlSurfaceMode(look = look, glassEnabled = glassEnabled)
    val bevelPolarity = rememberRetroBevelPolarity(
        look = look,
        interactionSource = interactionSource,
        selectedOrChecked = active,
    )
    val needsPressedState = isSkeuomorphBevel ||
        (!isRetroBevel && enabled && look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN)
    val isPressed = if (needsPressedState) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val spec = resolveThemedIconButtonSurfaceSpec(
        look = look,
        colorScheme = colorScheme,
        colors = colors,
        shape = shape,
        cornerSmall = layout.cornerSmall,
        enabled = enabled,
        isPressed = isPressed,
        glassEnabled = glassEnabled,
        frostedMode = frostedMode,
        specularHighlight = lp.specularHighlight,
        isLight = lp.isLight,
        frostedBorderColor = frostedBorderColor,
    )
    val iconCornerSpec = resolveFrostedControlCornerSpec(
        shape = shape,
        defaultCornerRadius = layout.cornerLarge,
    )
    val surfaceModifier = when (spec.kind) {
        ThemedIconButtonSurfaceKind.NONE -> {
            if (isRetroBevel) {
                Modifier.retroBevelChrome(
                    look = look,
                    polarity = bevelPolarity,
                )
            } else {
                borderColor?.let { border ->
                    Modifier.border(borderWidth, border, shape)
                } ?: Modifier
            }
        }

        ThemedIconButtonSurfaceKind.RETRO_BEVEL ->
            Modifier
                .clip(shape)
                .background(spec.baseContainer, shape)
                .retroBevelChrome(
                    look = look,
                    polarity = bevelPolarity,
                )

        ThemedIconButtonSurfaceKind.FROSTED_STANDALONE_GLASS -> {
            val frosted = spec.frostedButtonSurface!!
            Modifier
                .clip(shape)
                .liquidGlassSurface(
                    tint = frosted.effectiveTint,
                    accent = colorScheme.primary,
                    highlight = lp.specularHighlight,
                    cornerRadius = iconCornerSpec.cornerRadius,
                    isLight = frosted.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    glassEnabled = true,
                    borderColor = frosted.rimBorderColor,
                    bottomCornerRadius = iconCornerSpec.bottomCornerRadius,
                    cornerRadii = iconCornerSpec.cornerRadii,
                )
        }

        ThemedIconButtonSurfaceKind.FROSTED_NESTED_INSET -> {
            val insetBackground = if (enabled) {
                spec.effectiveColors.containerColor
            } else {
                spec.effectiveColors.disabledContainerColor
            }
            Modifier
                .clip(shape)
                .then(
                    if (drawStandardBackgroundInModifier) {
                        Modifier.background(insetBackground, shape)
                    } else {
                        Modifier
                    },
                )
                .border(
                    border = resolveNestedFrostedIconButtonBorder(
                        frostedBorderColor = frostedBorderColor,
                        look = look,
                        colorScheme = colorScheme,
                        isLight = lp.isLight,
                        insetColor = spec.nestedInsetFill,
                    ),
                    shape = shape,
                )
        }

        ThemedIconButtonSurfaceKind.AQUA_PORCELAIN -> {
            val aqua = spec.aquaGelStyle!!
            Modifier
                .clip(shape)
                .macAquaGel(
                    base = aqua.base,
                    highlight = aqua.highlight,
                    cornerRadius = aqua.cornerRadius,
                )
                .then(
                    if (highContrast && borderColor != null) {
                        Modifier.border(borderWidth, borderColor, shape)
                    } else {
                        Modifier
                    },
                )
        }

        ThemedIconButtonSurfaceKind.GLOSS ->
            Modifier
                .themedAeroGlossControl(
                    tint = spec.baseContainer,
                    shape = shape,
                    defaultCornerRadius = layout.cornerLarge,
                    drawRim = true,
                )
                .then(
                    if (highContrast && borderColor != null) {
                        Modifier.border(borderWidth, borderColor, shape)
                    } else {
                        Modifier
                    },
                )

        ThemedIconButtonSurfaceKind.FROSTED_OPAQUE_FALLBACK,
        ThemedIconButtonSurfaceKind.SKEUOMORPH_BEVEL,
        ThemedIconButtonSurfaceKind.STANDARD,
        -> {
            val resolvedBackground = if (enabled) {
                spec.effectiveColors.containerColor
            } else {
                spec.effectiveColors.disabledContainerColor
            }
            Modifier
                .then(
                    if (drawStandardBackgroundInModifier && resolvedBackground != Color.Transparent) {
                        Modifier
                            .clip(shape)
                            .background(resolvedBackground, shape)
                    } else {
                        Modifier
                    },
                )
                .then(
                    borderColor?.let { border ->
                        Modifier.border(borderWidth, border, shape)
                    } ?: Modifier,
                )
        }
    }.then(
        if (spec.applySkeuomorphBevel) {
            Modifier.skeuomorphRoundedBevelForShape(
                shape = shape,
                fallbackCornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                raised = !active && !isPressed,
                drawRim = drawBevelRim,
                omitBottomEdgeWhenFlat = false,
                enabled = enabled,
            )
        } else {
            Modifier
        },
    )
    return ResolvedThemedIconButtonSurface(
        modifier = surfaceModifier,
        effectiveColors = spec.effectiveColors,
    )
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
                modifier = sizedModifier,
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

data class ThemedLinearProgressStyle(
    val strokeCap: StrokeCap,
    val gapSize: Dp?,
    val suppressStopIndicator: Boolean,
)

fun resolveThemedLinearProgressStyle(
    progressTrackShape: Shape,
    cornerProfile: CornerProfile? = null,
): ThemedLinearProgressStyle = if (
    cornerProfile == CornerProfile.SHARP ||
    progressTrackShape == RectangleShape ||
    progressTrackShape is CutCornerShape
) {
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

fun resolveThemedLinearProgressStyle(look: ResolvedLook): ThemedLinearProgressStyle = resolveThemedLinearProgressStyle(
    progressTrackShape = look.progressTrackShape,
    cornerProfile = look.cornerProfile,
)

fun resolveThemedCircularProgressStrokeCap(
    progressTrackShape: Shape,
    cornerProfile: CornerProfile? = null,
): StrokeCap = if (
    cornerProfile == CornerProfile.SHARP ||
    progressTrackShape == RectangleShape ||
    progressTrackShape is CutCornerShape
) {
    StrokeCap.Butt
} else {
    StrokeCap.Round
}

fun resolveThemedCircularProgressStrokeCap(look: ResolvedLook): StrokeCap = resolveThemedCircularProgressStrokeCap(
    progressTrackShape = look.progressTrackShape,
    cornerProfile = look.cornerProfile,
)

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
) {
    val look = LocalLinkpointLook.current
    when (look.controlProfile.progressStyle) {
        SkinProgressStyle.RETRO_BEVEL -> SkinRetroCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.MAC_AQUA_GEL -> SkinMacAquaCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SKEUOMORPH_GROOVE -> SkinSkeuomorphCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SEGMENTED_BLOCKS -> SkinSegmentedBlocksCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SEGMENTED_PILLS -> SkinSegmentedPillsCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.CHAMFERED_HUD -> SkinChamferedHudCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.STARGATE_CHEVRONS -> SkinStargateChevronsCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.HAIRLINE_RULE -> SkinHairlineRuleCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SHARP_BLOCK -> SkinSharpBlockCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.GLASS_SPECULAR -> SkinGlassSpecularCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
        )

        SkinProgressStyle.SOFT_ROUNDED -> SkinSoftRoundedCircularProgressIndicator(
            progress = progress,
            modifier = modifier,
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
 * [SkinControlProfile.progressStyle].
 */
@Composable
fun ThemedCircularProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    DispatchThemedCircularProgressIndicator(
        progress = null,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        strokeWidth = strokeWidth,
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
) {
    DispatchThemedCircularProgressIndicator(
        progress = progress,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        strokeWidth = strokeWidth,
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
