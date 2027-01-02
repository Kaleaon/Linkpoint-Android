package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

fun resolveThemedChipFrostedRimColor(
    frostedChipSurface: FrostedControlSurfaceSpec,
    enabled: Boolean,
    isActiveVisual: Boolean,
    stateTokens: ThemedControlStateTokens,
): Color = when {
    !enabled && isActiveVisual -> stateTokens.chipDisabledSelectedBorderColor
    !enabled -> stateTokens.chipDisabledBorderColor
    else -> frostedChipSurface.rimBorderColor
}

fun Modifier.buildThemedChipFrostedModifier(
    frostedChipSurface: FrostedControlSurfaceSpec?,
    enabled: Boolean,
    isActiveVisual: Boolean,
    look: ResolvedLook,
    cs: ColorScheme,
    lp: LinkpointColors,
    layout: LayoutPack,
    stateTokens: ThemedControlStateTokens,
    resolvedShape: Shape,
): Modifier {
    if (frostedChipSurface == null) return this
    val chipRimColor = resolveThemedChipFrostedRimColor(
        frostedChipSurface = frostedChipSurface,
        enabled = enabled,
        isActiveVisual = isActiveVisual,
        stateTokens = stateTokens,
    )
    val chipCornerRadii = resolveThemedSurfaceCornerRadii(resolvedShape)
    val frostedCornerRadius = chipCornerRadii?.let { maxOf(it.topStart, it.topEnd) }
        ?: resolveThemedSurfaceUniformCornerRadius(resolvedShape)
        ?: layout.cornerSmall.coerceAtLeast(10.dp)
    val frostedBottomCornerRadius = chipCornerRadii?.let { maxOf(it.bottomStart, it.bottomEnd) }
        ?: frostedCornerRadius
    return clip(resolvedShape)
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
}

fun resolveThemedChipAccentLook(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    accent: Color?,
): ResolvedLook {
    if (accent == null || accent == colorScheme.primary) return look
    val calibratedContent = ColorContrast.bestOnColor(
        container = accent.copy(alpha = 1f),
        preferred = look.chipActiveContent,
        alternate = colorScheme.onSurface,
        minRatio = look.textFloor,
    )
    return look.copy(
        chipActiveContainer = accent,
        chipActiveContent = calibratedContent,
    )
}

fun Modifier.resolveThemedChipSemanticsModifier(
    contentDescription: String?,
    accessibilityLabel: String?,
    stateDescription: String?,
    role: Role?,
    checked: Boolean?,
    includeRoleAndToggleState: Boolean,
    onClickLabel: String? = null,
): Modifier {
    val effectiveCd = contentDescription ?: accessibilityLabel?.takeIf { it.isNotBlank() }
    val resolvedRole = when {
        !includeRoleAndToggleState -> null
        checked != null -> if (role == null || role == Role.Button) Role.Checkbox else role
        else -> role
    }
    val includeToggleState = includeRoleAndToggleState && checked != null
    val resolvedOnClickLabel = onClickLabel?.takeIf { it.isNotBlank() }
    if (
        effectiveCd == null &&
        stateDescription == null &&
        resolvedRole == null &&
        !includeToggleState &&
        resolvedOnClickLabel == null
    ) {
        return this
    }
    return semantics(mergeDescendants = effectiveCd != null || stateDescription != null) {
        if (effectiveCd != null) this.contentDescription = effectiveCd
        if (stateDescription != null) this.stateDescription = stateDescription
        if (resolvedRole != null) this.role = resolvedRole
        if (includeRoleAndToggleState && checked != null) {
            this.toggleableState = ToggleableState(checked)
        }
        if (resolvedOnClickLabel != null) {
            onClick(label = resolvedOnClickLabel, action = null)
        }
    }
}

fun wrapThemedChipTrailingContent(
    trailingContent: (@Composable RowScope.() -> Unit)?,
): (@Composable () -> Unit)? = trailingContent?.let { content ->
    {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            content = content,
        )
    }
}

fun resolveThemedChipDisplayLabel(
    label: String,
    isActive: Boolean,
    look: ResolvedLook,
    pack: LayoutPack,
): String = when {
    look.isCommandPromptChrome && isActive && label.isNotBlank() -> "> ${label.uppercase()}"
    pack.uppercaseHeaders -> label.uppercase()
    else -> label
}

/**
 * String-label overload of [ThemedChip] for non-HUD filter, toggle, radio, and action chips
 * inside opaque screens, sheets, drawers, and dialogs.
 *
 * Delegates directly to [ThemedChip] so chip-disabled layout packs (such as Metro) render flat,
 * borderless hairline controls while chip-enabled packs retain their full chip styling.
 */
@Composable
fun ThemedChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    accent: Color? = null,
    role: Role? = null,
    selected: Boolean? = null,
    checked: Boolean? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    respectLookChips: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    // Critical-action chips in narrow panes opt into 2 so the label
    // wraps instead of ellipsizing at large font scales.
    labelMaxLines: Int = 1,
) {
    val pack = LocalLinkpointLayout.current
    val resolvedLook = LocalLinkpointLook.current
    val isActive = checked ?: selected ?: active
    val displayLabel = resolveThemedChipDisplayLabel(
        label = label,
        isActive = isActive,
        look = resolvedLook,
        pack = pack,
    )
    val effectiveContentDescription = contentDescription
        ?: label.takeIf {
            resolvedLook.isCommandPromptChrome &&
                isActive &&
                accessibilityLabel.isNullOrBlank() &&
                it.isNotBlank()
        }
    val clearLabelSemantics =
        !effectiveContentDescription.isNullOrBlank() || !accessibilityLabel.isNullOrBlank()
    ThemedChip(
        onClick = onClick,
        label = {
            val baseLabelStyle = LocalTextStyle.current
            val labelStyle = if (pack.uppercaseHeaders) {
                baseLabelStyle.copy(
                    fontWeight = if (isActive) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Medium
                    },
                    letterSpacing = resolvedLook.chipLabelLetterSpacing,
                )
            } else {
                baseLabelStyle.copy(
                    fontWeight = if (isActive) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Medium
                    },
                )
            }
            Text(
                text = displayLabel,
                style = labelStyle,
                maxLines = labelMaxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = if (clearLabelSemantics) {
                    Modifier.clearAndSetSemantics {}
                } else {
                    Modifier
                },
            )
        },
        modifier = modifier.defaultMinSize(minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
        selected = selected,
        enabled = enabled,
        leadingIcon = leadingContent ?: icon?.let { iconVector ->
            {
                Icon(
                    imageVector = iconVector,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        },
        shape = shape,
        playInteractionSound = playInteractionSound,
        respectLookChips = respectLookChips,
        interactionSource = interactionSource,
        checked = checked,
        role = role,
        accent = accent,
        contentDescription = effectiveContentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        trailingContent = trailingContent,
        active = active,
        onClickLabel = onClickLabel,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel,
    )
}

@Composable
internal fun resolveEffectiveThemedFilterChipBorder(
    enabled: Boolean,
    selected: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    isRetroBevel: Boolean,
    useFrostedGlass: Boolean,
    useAeroGloss: Boolean,
    useAquaSelectedGel: Boolean,
    useNestedFrostedInset: Boolean,
    useNestedAeroInset: Boolean = false,
): BorderStroke? = when {
    shouldSuppressThemedFilterChipBorder(
        isRetroBevel = isRetroBevel,
        useFrostedGlass = useFrostedGlass,
        useAeroGloss = useAeroGloss,
        useAquaSelectedGel = useAquaSelectedGel,
    ) -> null

    useNestedFrostedInset -> when {
        !enabled -> FilterChipDefaults.filterChipBorder(
            enabled = false,
            selected = selected,
            borderColor = look.chipBorderColor,
            selectedBorderColor = look.chipActiveContainer,
            disabledBorderColor = stateTokens.chipDisabledBorderColor,
            disabledSelectedBorderColor = stateTokens.chipDisabledSelectedBorderColor,
            borderWidth = look.controlBorderWidth,
            selectedBorderWidth = look.controlBorderWidth,
        )

        selected -> FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = true,
            borderColor = look.chipBorderColor,
            selectedBorderColor = resolveNestedFrostedActiveChipBorderColor(
                look = look,
                colorScheme = colorScheme,
                isLight = look.isLight,
            ),
            borderWidth = look.controlBorderWidth,
            selectedBorderWidth = look.controlBorderWidth,
        )

        else -> resolveFrostedInsetBorder(look = look, colorScheme = colorScheme)
    }

    useNestedAeroInset -> when {
        !enabled -> FilterChipDefaults.filterChipBorder(
            enabled = false,
            selected = selected,
            borderColor = look.chipBorderColor,
            selectedBorderColor = look.chipActiveContainer,
            disabledBorderColor = stateTokens.chipDisabledBorderColor,
            disabledSelectedBorderColor = stateTokens.chipDisabledSelectedBorderColor,
            borderWidth = look.controlBorderWidth,
            selectedBorderWidth = look.controlBorderWidth,
        )

        selected -> {
            val activeFill = resolveAeroNestedInsetContainerColor(
                baseContainer = look.chipActiveContainer,
                hostSurface = look.cardSurface,
                fallbackSurface = colorScheme.surface,
            )
            FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = true,
                borderColor = look.chipBorderColor,
                selectedBorderColor = resolveAeroNestedInsetRimColor(
                    preferredRim = colorScheme.primary,
                    insetContainer = activeFill,
                    hostSurface = look.cardSurface,
                    look = look,
                ),
                borderWidth = look.controlBorderWidth,
                selectedBorderWidth = look.controlBorderWidth,
            )
        }

        else -> {
            val inactiveFill = resolveAeroNestedInsetContainerColor(
                baseContainer = look.chipInactiveContainer,
                hostSurface = look.cardSurface,
                fallbackSurface = colorScheme.surface,
            )
            FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = false,
                borderColor = resolveAeroNestedInsetRimColor(
                    preferredRim = look.chipBorderColor,
                    insetContainer = inactiveFill,
                    hostSurface = look.cardSurface,
                    look = look,
                ),
                selectedBorderColor = look.chipActiveContainer,
                borderWidth = look.controlBorderWidth,
                selectedBorderWidth = look.controlBorderWidth,
            )
        }
    }

    else -> resolveThemedFilterChipBorder(
        enabled = enabled,
        selected = selected,
        look = look,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
    )
}

@Composable
internal fun resolveEffectiveThemedAssistChipBorder(
    enabled: Boolean,
    active: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    isRetroBevel: Boolean,
    useFrostedGlass: Boolean,
    useAeroGloss: Boolean,
    useAquaSelectedGel: Boolean,
    useNestedFrostedInset: Boolean,
    useNestedAeroInset: Boolean = false,
): BorderStroke? = when {
    shouldSuppressThemedFilterChipBorder(
        isRetroBevel = isRetroBevel,
        useFrostedGlass = useFrostedGlass,
        useAeroGloss = useAeroGloss,
        useAquaSelectedGel = useAquaSelectedGel,
    ) -> null

    useNestedFrostedInset -> when {
        !enabled -> AssistChipDefaults.assistChipBorder(
            enabled = false,
            borderColor = if (active) look.chipActiveContainer else look.chipBorderColor,
            disabledBorderColor = if (active) {
                stateTokens.chipDisabledSelectedBorderColor
            } else {
                stateTokens.chipDisabledBorderColor
            },
            borderWidth = look.controlBorderWidth,
        )

        active -> AssistChipDefaults.assistChipBorder(
            enabled = true,
            borderColor = resolveNestedFrostedActiveChipBorderColor(
                look = look,
                colorScheme = colorScheme,
                isLight = look.isLight,
            ),
            borderWidth = look.controlBorderWidth,
        )

        else -> resolveFrostedInsetBorder(look = look, colorScheme = colorScheme)
    }

    useNestedAeroInset -> when {
        !enabled -> AssistChipDefaults.assistChipBorder(
            enabled = false,
            borderColor = if (active) look.chipActiveContainer else look.chipBorderColor,
            disabledBorderColor = if (active) {
                stateTokens.chipDisabledSelectedBorderColor
            } else {
                stateTokens.chipDisabledBorderColor
            },
            borderWidth = look.controlBorderWidth,
        )

        active -> {
            val activeFill = resolveAeroNestedInsetContainerColor(
                baseContainer = look.chipActiveContainer,
                hostSurface = look.cardSurface,
                fallbackSurface = colorScheme.surface,
            )
            AssistChipDefaults.assistChipBorder(
                enabled = true,
                borderColor = resolveAeroNestedInsetRimColor(
                    preferredRim = colorScheme.primary,
                    insetContainer = activeFill,
                    hostSurface = look.cardSurface,
                    look = look,
                ),
                borderWidth = look.controlBorderWidth,
            )
        }

        else -> {
            val inactiveFill = resolveAeroNestedInsetContainerColor(
                baseContainer = look.chipInactiveContainer,
                hostSurface = look.cardSurface,
                fallbackSurface = colorScheme.surface,
            )
            AssistChipDefaults.assistChipBorder(
                enabled = true,
                borderColor = resolveAeroNestedInsetRimColor(
                    preferredRim = look.chipBorderColor,
                    insetContainer = inactiveFill,
                    hostSurface = look.cardSurface,
                    look = look,
                ),
                borderWidth = look.controlBorderWidth,
            )
        }
    }

    else -> resolveThemedAssistChipBorder(
        enabled = enabled,
        look = look,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
        active = active,
    )
}

@Composable
internal fun ThemedCombinedClickableChip(
    enabled: Boolean,
    isActive: Boolean,
    selectedState: Boolean?,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    useFrostedGlass: Boolean,
    forceOpaqueContainer: Boolean,
    aquaGelStyle: MacAquaButtonGelStyle?,
    applyAquaUnselectedPorcelain: Boolean,
    useAeroGloss: Boolean,
    frostedChipSurface: FrostedControlSurfaceSpec?,
    applyRetroBevel: Boolean,
    useNestedFrostedInset: Boolean,
    useNestedAeroInset: Boolean = false,
    border: BorderStroke?,
    minHeight: Dp,
    resolvedShape: Shape,
    modifier: Modifier,
    baseChromeModifier: Modifier,
    drawInteractiveBorder: Boolean,
    chipSemanticsModifier: Modifier,
    onClickLabel: String?,
    contentDescription: String?,
    accessibilityLabel: String?,
    role: Role,
    onLongClickLabel: String?,
    onLongClick: () -> Unit,
    sound: UiInteractionSound?,
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit,
    leadingIcon: (@Composable () -> Unit)?,
    label: @Composable () -> Unit,
    trailingIcon: (@Composable () -> Unit)?,
) {
    val (containerColor, labelColor) = resolveThemedCombinedChipColors(
        enabled = enabled,
        isActive = isActive,
        look = look,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
        useFrostedGlass = useFrostedGlass,
        forceOpaqueContainer = forceOpaqueContainer,
        useAquaSelectedGel = aquaGelStyle != null,
        aquaSelectedGelBase = aquaGelStyle?.base,
        aquaSelectedGelContentColor = aquaGelStyle?.contentColor,
        useAquaUnselectedPorcelain = applyAquaUnselectedPorcelain,
        useAeroGloss = useAeroGloss,
        frostedSurface = frostedChipSurface,
        useRetroBevelContainer = applyRetroBevel,
        useNestedFrostedInset = useNestedFrostedInset,
        useNestedAeroInset = useNestedAeroInset,
    )
    val densityTokens = look.densityTokens
    val combinedModifier = modifier
        .then(baseChromeModifier)
        .themedInteractiveState(
            interactionSource = interactionSource,
            enabled = enabled,
            shape = resolvedShape,
            pointerIcon = PointerIcon.Hand,
            stateTokens = stateTokens,
            drawBorder = drawInteractiveBorder,
        )
        .clip(resolvedShape)
        .background(containerColor, resolvedShape)
        .themedChipBorderOutline(border, resolvedShape)
        .audioCombinedClickable(
            onClickLabel = onClickLabel?.takeIf { it.isNotBlank() }
                ?: contentDescription?.takeIf { it.isNotBlank() }
                ?: accessibilityLabel?.takeIf { it.isNotBlank() }
                ?: "Select",
            enabled = enabled,
            role = role,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            sound = sound,
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            onClick = onClick,
        )
        .then(
            if (selectedState != null) {
                Modifier.semantics { this.selected = selectedState }
            } else {
                Modifier
            },
        )
        .then(chipSemanticsModifier)
    Box(
        modifier = combinedModifier,
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides labelColor) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = minHeight)
                    .padding(horizontal = densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (leadingIcon != null) {
                    CompositionLocalProvider(LocalContentColor provides labelColor) {
                        leadingIcon()
                    }
                }
                ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                    label()
                }
                if (trailingIcon != null) {
                    CompositionLocalProvider(LocalContentColor provides labelColor) {
                        trailingIcon()
                    }
                }
            }
        }
    }
}

private fun resolveThemedCombinedChipColors(
    enabled: Boolean,
    isActive: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    useFrostedGlass: Boolean,
    forceOpaqueContainer: Boolean,
    useAquaSelectedGel: Boolean,
    aquaSelectedGelBase: Color?,
    aquaSelectedGelContentColor: Color?,
    useAquaUnselectedPorcelain: Boolean,
    useAeroGloss: Boolean,
    frostedSurface: FrostedControlSurfaceSpec?,
    useRetroBevelContainer: Boolean,
    useNestedFrostedInset: Boolean,
    useNestedAeroInset: Boolean = false,
): Pair<Color, Color> {
    val nestedInsetFill = if (useNestedFrostedInset) {
        resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = look.isLight)
    } else {
        Color.Unspecified
    }
    val containerColor = when {
        !enabled && isActive -> when {
            useRetroBevelContainer || useFrostedGlass -> Color.Transparent
            useNestedFrostedInset -> stateTokens.chipDisabledSelectedContainerColor.copy(alpha = 0.65f)
            forceOpaqueContainer -> stateTokens.chipDisabledSelectedContainerColor.copy(alpha = 1f)
            else -> stateTokens.chipDisabledSelectedContainerColor
        }

        !enabled -> when {
            useRetroBevelContainer || useFrostedGlass -> Color.Transparent
            useNestedFrostedInset -> nestedInsetFill.copy(alpha = nestedInsetFill.alpha * 0.6f)
            forceOpaqueContainer -> stateTokens.chipDisabledContainerColor.copy(alpha = 1f)
            else -> stateTokens.chipDisabledContainerColor
        }

        isActive -> when {
            useRetroBevelContainer || useFrostedGlass || useAquaSelectedGel || useAeroGloss -> Color.Transparent

            useNestedFrostedInset -> look.chipActiveContainer.copy(alpha = 0.88f)

            useNestedAeroInset -> resolveAeroNestedInsetContainerColor(
                baseContainer = look.chipActiveContainer,
                hostSurface = look.cardSurface,
                fallbackSurface = colorScheme.surface,
            )

            forceOpaqueContainer -> look.chipActiveContainer.copy(alpha = 1f)

            else -> look.chipActiveContainer
        }

        else -> when {
            useRetroBevelContainer || useFrostedGlass || useAeroGloss || useAquaUnselectedPorcelain -> Color.Transparent

            useNestedFrostedInset -> nestedInsetFill

            useNestedAeroInset -> resolveAeroNestedInsetContainerColor(
                baseContainer = look.chipInactiveContainer,
                hostSurface = look.cardSurface,
                fallbackSurface = colorScheme.surface,
            )

            forceOpaqueContainer -> look.chipInactiveContainer.copy(alpha = 1f)

            else -> look.chipInactiveContainer
        }
    }
    val contentColor = when {
        !enabled -> if (isActive) stateTokens.chipDisabledSelectedContentColor else stateTokens.chipDisabledContentColor

        isActive -> when {
            useFrostedGlass && frostedSurface != null -> frostedSurface.calibrateForeground(look.chipActiveContent)

            useNestedFrostedInset -> calibrateNestedFrostedForeground(
                rawForeground = look.chipActiveContent,
                look = look,
                colorScheme = colorScheme,
                isLight = look.isLight,
                insetColor = containerColor,
            )

            useNestedAeroInset -> resolveAeroNestedInsetForeground(
                containerColor = containerColor,
                preferred = look.chipActiveContent,
                alternate = colorScheme.onPrimaryContainer,
                look = look,
            )

            useAquaSelectedGel && aquaSelectedGelContentColor != null -> aquaSelectedGelContentColor

            useAquaSelectedGel && aquaSelectedGelBase != null -> ColorContrast.bestOnColor(
                container = aquaSelectedGelBase.copy(alpha = 1f),
                preferred = look.chipActiveContent,
                alternate = colorScheme.onSurface,
                minRatio = ColorContrast.textFloor(stateTokens.highContrast || look.highContrast),
            )

            else -> look.chipActiveContent
        }

        else -> when {
            useFrostedGlass && frostedSurface != null -> frostedSurface.calibrateForeground(look.chipInactiveContent)

            useNestedFrostedInset -> calibrateNestedFrostedForeground(
                rawForeground = look.chipInactiveContent,
                look = look,
                colorScheme = colorScheme,
                isLight = look.isLight,
                insetColor = nestedInsetFill,
            )

            useNestedAeroInset -> resolveAeroNestedInsetForeground(
                containerColor = containerColor,
                preferred = look.chipInactiveContent,
                alternate = colorScheme.onSurface,
                look = look,
            )

            useAquaUnselectedPorcelain -> {
                val base = if (forceOpaqueContainer) look.chipInactiveContainer.copy(alpha = 1f) else look.chipInactiveContainer
                val isLightBackdrop = ColorContrast.isLightSurface(base)
                ColorContrast.bestOnAquaPorcelainColor(
                    base = base,
                    highlight = ColorContrast.aquaPorcelainHighlightFor(
                        colorScheme = colorScheme,
                        isLightBackdrop = isLightBackdrop,
                        specularHighlight = look.specularHighlight,
                    ),
                    shadow = colorScheme.scrim,
                    preferred = look.chipInactiveContent,
                    alternate = colorScheme.onSurface,
                    isLightBackdrop = isLightBackdrop,
                    minRatio = look.textFloor,
                )
            }

            else -> look.chipInactiveContent
        }
    }
    return containerColor to contentColor
}

private fun Modifier.themedChipBorderOutline(
    border: BorderStroke?,
    shape: Shape,
): Modifier = if (border == null) {
    this
} else {
    drawWithContent {
        drawContent()
        val strokePx = border.width.toPx()
        if (strokePx > 0f) {
            drawOutline(
                outline = shape.createOutline(size, layoutDirection, this),
                brush = border.brush,
                style = Stroke(width = strokePx),
            )
        }
    }
}
