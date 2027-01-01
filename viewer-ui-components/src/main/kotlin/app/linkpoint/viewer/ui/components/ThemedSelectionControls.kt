package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ChipColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.rememberWindowWidthDp
import java.util.Locale

/**
 * Returns whether [ThemedChip] should delegate to [ThemedHairlineChipTab] in chip-disabled layout
 * packs (such as Metro or Swiss Grid). Only non-toggleable [Role.Tab] chips use the borderless
 * hairline tab representation; action, toggle, radio, and untyped chips stay framed via
 * `FilterChip` / `AssistChip`.
 */
fun shouldRouteThemedChipToHairlineTab(
    chipsEnabled: Boolean,
    role: Role?,
    checked: Boolean?,
): Boolean = !chipsEnabled && role == Role.Tab && checked == null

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
    compactHairline: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    checked: Boolean? = null,
    role: Role? = null,
    accent: Color? = null,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    active: Boolean = false,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = resolveThemedChipAccentLook(LocalLinkpointLook.current, cs, accent)
    if (respectLookChips && !look.chipsEnabled) return
    val effectiveSelected = checked ?: selected
    val isActiveVisual = effectiveSelected ?: active
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val frostedMode = rememberFrostedControlSurfaceMode(look = look, glassEnabled = glassEnabled)
    val useFrostedGlass = frostedMode == FrostedControlSurfaceMode.STANDALONE_GLASS
    val useNestedFrostedInset = frostedMode == FrostedControlSurfaceMode.NESTED_INSET
    val forceOpaqueContainer = frostedMode == FrostedControlSurfaceMode.OPAQUE_FALLBACK
    val stateTokens = rememberThemedControlStateTokens(look = look, colorScheme = cs)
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
    val glossChipTint = if (isActiveVisual) look.chipActiveContainer else look.chipInactiveContainer
    val useAeroGloss = isGlossSurface &&
        enabled &&
        glossChipTint != Color.Transparent &&
        glossChipTint.alpha > 0f
    val applyAquaSelectedGel = isAquaSurface &&
        enabled &&
        isActiveVisual &&
        look.chipActiveContainer.alpha > 0f
    val applyAquaUnselectedPorcelain = isAquaSurface &&
        enabled &&
        !isActiveVisual &&
        look.chipInactiveContainer != Color.Transparent
    val aquaUnselectedPorcelainContainer = if (forceOpaqueContainer) {
        look.chipInactiveContainer.copy(alpha = 1f)
    } else {
        look.chipInactiveContainer
    }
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
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled),
            foreground = look.chipActiveContent,
            alternateForeground = cs.onSurface,
            pressed = isPressed,
            cornerRadius = aquaChipCornerRadius,
        )
    } else {
        null
    }
    val chipBevelPolarity = resolveRetroBevelPolarity(
        selectedOrChecked = isActiveVisual,
        pressed = isPressed,
    )
    val frostedChipSurface = if (useFrostedGlass && look.chipsEnabled) {
        val baseChipContainer = when {
            !enabled && isActiveVisual -> stateTokens.chipDisabledSelectedContainerColor
            !enabled -> stateTokens.chipDisabledContainerColor
            isActiveVisual -> look.chipActiveContainer
            else -> look.chipInactiveContainer
        }
        val frostedAlpha = if (isActiveVisual) 0.88f else 0.76f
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
    val frostedChipModifier = Modifier.buildThemedChipFrostedModifier(
        frostedChipSurface = frostedChipSurface,
        enabled = enabled,
        isActiveVisual = isActiveVisual,
        look = look,
        cs = cs,
        lp = lp,
        layout = layout,
        stateTokens = stateTokens,
        resolvedShape = resolvedShape,
    )
    val applyRetroBevel = retroBevel.enabled || isRetroBevel
    val retroBevelChipContainerColor = if (applyRetroBevel) {
        when {
            !enabled && isActiveVisual -> stateTokens.chipDisabledSelectedContainerColor
            !enabled -> stateTokens.chipDisabledContainerColor
            isActiveVisual -> look.chipActiveContainer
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
                applyRetroBevel -> retroBevelChipSurfaceModifier.retroBevelChrome(
                    look = look,
                    polarity = chipBevelPolarity,
                )

                isSkeuomorphBevel && look.chipsEnabled -> Modifier.skeuomorphRoundedBevelForShape(
                    shape = resolvedShape,
                    fallbackCornerRadius = layout.cornerSmall.coerceAtLeast(10.dp),
                    raised = !isActiveVisual && !isPressed,
                    drawRim = false,
                    omitBottomEdgeWhenFlat = false,
                    enabled = enabled,
                )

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
                            containerColor = aquaUnselectedPorcelainContainer,
                            paintBaseFill = true,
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

    // Tab/radio/selected chips: merge semantics so the caller's testTag, role,
    // selected state and the chip's OnClick are one node. Without this,
    // onNodeWithTag(...).performClick() degrades to coordinate touch and
    // silently misses when the chip is clipped in a scrollable tab strip.
    val mergeChipSemantics =
        (selected != null || role == Role.Tab || role == Role.RadioButton) &&
            trailingContent == null
    val chipMergeModifier =
        if (mergeChipSemantics) Modifier.semantics(mergeDescendants = true) {} else Modifier

    if (shouldRouteThemedChipToHairlineTab(chipsEnabled = look.chipsEnabled, role = role, checked = checked)) {
        val hairlineTokens = resolveHairlineChipTabTokens(
            selected = effectiveSelected ?: if (active) true else null,
            enabled = enabled,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
            accent = accent,
        )
        ThemedHairlineChipTab(
            onClick = onClick,
            label = if (compactHairline) label else densityPaddedLabel,
            modifier = chipMergeModifier.then(modifier),
            selected = selected,
            enabled = enabled,
            playInteractionSound = playInteractionSound,
            leadingIcon = leadingIcon,
            interactionSource = resolvedInteractionSource,
            tokens = hairlineTokens,
            minTouchTarget = densityTokens.minTouchTarget,
            horizontalPadding = if (compactHairline) densityTokens.hudChipHorizontalPadding else densityTokens.menuItemHorizontalPadding,
            verticalPadding = if (compactHairline) densityTokens.menuItemVerticalPadding else densityTokens.controlVerticalPadding,
            trailingContent = trailingContent,
            semanticsModifier = Modifier.resolveThemedChipSemanticsModifier(contentDescription, accessibilityLabel, stateDescription, role, checked, false),
            checked = checked,
            role = role,
            onClickLabel = onClickLabel,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
        )
        return
    }

    val chipSemanticsModifier = Modifier.resolveThemedChipSemanticsModifier(
        contentDescription = contentDescription,
        accessibilityLabel = accessibilityLabel,
        stateDescription = stateDescription,
        role = role,
        checked = checked,
        includeRoleAndToggleState = true,
        onClickLabel = if (onLongClick != null) null else onClickLabel,
    )
    val chipTrailingIcon = wrapThemedChipTrailingContent(trailingContent)
    CompositionLocalProvider(LocalFocusRingShape provides resolvedShape) {
        if (effectiveSelected != null) {
            val filterColors = resolveThemedFilterChipColors(
                selected = effectiveSelected,
                look = look,
                colorScheme = cs,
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
            )
            val filterBorder = if (
                shouldSuppressThemedFilterChipBorder(
                    isRetroBevel = isRetroBevel,
                    useFrostedGlass = useFrostedGlass,
                    useAeroGloss = useAeroGloss,
                    useAquaSelectedGel = aquaGelStyle != null,
                )
            ) {
                null
            } else if (useNestedFrostedInset) {
                when {
                    !enabled -> FilterChipDefaults.filterChipBorder(
                        enabled = false,
                        selected = effectiveSelected,
                        borderColor = look.chipBorderColor,
                        selectedBorderColor = look.chipActiveContainer,
                        disabledBorderColor = stateTokens.chipDisabledBorderColor,
                        disabledSelectedBorderColor = stateTokens.chipDisabledSelectedBorderColor,
                        borderWidth = look.controlBorderWidth,
                        selectedBorderWidth = look.controlBorderWidth,
                    )

                    effectiveSelected -> FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = true,
                        borderColor = look.chipBorderColor,
                        selectedBorderColor = resolveNestedFrostedActiveChipBorderColor(
                            look = look,
                            colorScheme = cs,
                            isLight = look.isLight,
                        ),
                        borderWidth = look.controlBorderWidth,
                        selectedBorderWidth = look.controlBorderWidth,
                    )

                    else -> resolveFrostedInsetBorder(look = look, colorScheme = cs)
                }
            } else {
                resolveThemedFilterChipBorder(
                    enabled = enabled,
                    selected = effectiveSelected,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
            }
            if (onLongClick != null) {
                val (containerColor, labelColor) = resolveThemedCombinedChipColors(
                    enabled = enabled,
                    isActive = effectiveSelected,
                    look = look,
                    colorScheme = cs,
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
                )
                val iconColor = labelColor
                val resolvedCombinedRole = when {
                    checked != null -> if (role == null || role == Role.Button) Role.Checkbox else role
                    else -> role ?: Role.Button
                }
                val resolvedSound = if (playInteractionSound) {
                    if (checked != null) {
                        if (!checked) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF
                    } else {
                        UiInteractionSound.SELECTION_TICK
                    }
                } else {
                    null
                }
                val combinedModifier = chipMergeModifier
                    .then(sizedModifier)
                    .clip(resolvedShape)
                    .background(containerColor, resolvedShape)
                    .themedChipBorderOutline(filterBorder, resolvedShape)
                    .audioCombinedClickable(
                        onClickLabel = onClickLabel?.takeIf { it.isNotBlank() }
                            ?: contentDescription?.takeIf { it.isNotBlank() }
                            ?: accessibilityLabel?.takeIf { it.isNotBlank() }
                            ?: "Select",
                        enabled = enabled,
                        role = resolvedCombinedRole,
                        onLongClickLabel = onLongClickLabel,
                        onLongClick = onLongClick,
                        sound = resolvedSound,
                        interactionSource = resolvedInteractionSource,
                        indication = LocalIndication.current,
                        onClick = onClick,
                    )
                    .semantics { this.selected = effectiveSelected }
                    .then(chipSemanticsModifier)
                Box(
                    modifier = combinedModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalContentColor provides labelColor) {
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minHeight = FilterChipDefaults.Height)
                                .padding(horizontal = densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            if (leadingIcon != null) {
                                CompositionLocalProvider(LocalContentColor provides iconColor) {
                                    leadingIcon()
                                }
                            }
                            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                                densityPaddedLabel()
                            }
                            if (chipTrailingIcon != null) {
                                CompositionLocalProvider(LocalContentColor provides iconColor) {
                                    chipTrailingIcon()
                                }
                            }
                        }
                    }
                }
            } else {
                // ui-audio-primitive: ThemedFilterChip wraps Material3 FilterChip with UI audio
                FilterChip(
                    selected = effectiveSelected,
                    onClick = {
                        if (playInteractionSound) {
                            if (checked != null) LinkpointUiAudio.performToggle(performUiAudio, !checked) else performUiAudio(UiInteractionSound.SELECTION_TICK)
                        }
                        onClick()
                    },
                    label = densityPaddedLabel,
                    modifier = chipMergeModifier.then(sizedModifier).then(chipSemanticsModifier),
                    enabled = enabled,
                    leadingIcon = leadingIcon,
                    trailingIcon = chipTrailingIcon,
                    shape = resolvedShape,
                    interactionSource = resolvedInteractionSource,
                    colors = filterColors,
                    border = filterBorder,
                )
            }
        } else {
            val assistColors = resolveThemedAssistChipColors(
                look = look,
                colorScheme = cs,
                stateTokens = stateTokens,
                active = isActiveVisual,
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
            )
            val assistBorder = if (
                shouldSuppressThemedFilterChipBorder(
                    isRetroBevel = isRetroBevel,
                    useFrostedGlass = useFrostedGlass,
                    useAeroGloss = useAeroGloss,
                    useAquaSelectedGel = aquaGelStyle != null,
                )
            ) {
                null
            } else if (useNestedFrostedInset) {
                when {
                    !enabled -> AssistChipDefaults.assistChipBorder(
                        enabled = false,
                        borderColor = if (isActiveVisual) look.chipActiveContainer else look.chipBorderColor,
                        disabledBorderColor = if (isActiveVisual) {
                            stateTokens.chipDisabledSelectedBorderColor
                        } else {
                            stateTokens.chipDisabledBorderColor
                        },
                        borderWidth = look.controlBorderWidth,
                    )

                    isActiveVisual -> AssistChipDefaults.assistChipBorder(
                        enabled = true,
                        borderColor = resolveNestedFrostedActiveChipBorderColor(
                            look = look,
                            colorScheme = cs,
                            isLight = look.isLight,
                        ),
                        borderWidth = look.controlBorderWidth,
                    )

                    else -> resolveFrostedInsetBorder(look = look, colorScheme = cs)
                }
            } else {
                resolveThemedAssistChipBorder(
                    enabled = enabled,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                    active = isActiveVisual,
                )
            }
            if (onLongClick != null) {
                val (containerColor, labelColor) = resolveThemedCombinedChipColors(
                    enabled = enabled,
                    isActive = isActiveVisual,
                    look = look,
                    colorScheme = cs,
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
                )
                val iconColor = labelColor
                val combinedModifier = chipMergeModifier
                    .then(sizedModifier)
                    .clip(resolvedShape)
                    .background(containerColor, resolvedShape)
                    .themedChipBorderOutline(assistBorder, resolvedShape)
                    .audioCombinedClickable(
                        onClickLabel = onClickLabel?.takeIf { it.isNotBlank() }
                            ?: contentDescription?.takeIf { it.isNotBlank() }
                            ?: accessibilityLabel?.takeIf { it.isNotBlank() }
                            ?: "Select",
                        enabled = enabled,
                        role = role ?: Role.Button,
                        onLongClickLabel = onLongClickLabel,
                        onLongClick = onLongClick,
                        sound = if (playInteractionSound) UiInteractionSound.BUTTON_TAP else null,
                        interactionSource = resolvedInteractionSource,
                        indication = LocalIndication.current,
                        onClick = onClick,
                    )
                    .then(chipSemanticsModifier)
                Box(
                    modifier = combinedModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    CompositionLocalProvider(LocalContentColor provides labelColor) {
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minHeight = AssistChipDefaults.Height)
                                .padding(horizontal = densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            if (leadingIcon != null) {
                                CompositionLocalProvider(LocalContentColor provides iconColor) {
                                    leadingIcon()
                                }
                            }
                            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                                densityPaddedLabel()
                            }
                            if (chipTrailingIcon != null) {
                                CompositionLocalProvider(LocalContentColor provides iconColor) {
                                    chipTrailingIcon()
                                }
                            }
                        }
                    }
                }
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
                    modifier = chipMergeModifier.then(sizedModifier).then(chipSemanticsModifier),
                    enabled = enabled,
                    leadingIcon = leadingIcon,
                    trailingIcon = chipTrailingIcon,
                    shape = resolvedShape,
                    interactionSource = resolvedInteractionSource,
                    colors = assistColors,
                    border = assistBorder,
                )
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
            forceOpaqueContainer -> look.chipActiveContainer.copy(alpha = 1f)
            else -> look.chipActiveContainer
        }

        else -> when {
            useRetroBevelContainer || useFrostedGlass || useAeroGloss || useAquaUnselectedPorcelain -> Color.Transparent
            useNestedFrostedInset -> nestedInsetFill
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

@Composable
fun resolveThemedFilterChipColors(
    selected: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
    ),
    useFrostedGlass: Boolean = false,
    forceOpaqueContainer: Boolean = false,
    useAquaSelectedGel: Boolean = false,
    aquaSelectedGelBase: Color? = null,
    aquaSelectedGelContentColor: Color? = null,
    useAquaUnselectedPorcelain: Boolean = false,
    useAeroGloss: Boolean = false,
    frostedSurface: FrostedControlSurfaceSpec? = null,
    useRetroBevelContainer: Boolean = false,
    useNestedFrostedInset: Boolean = false,
): SelectableChipColors {
    val nestedInsetFill = if (useNestedFrostedInset) {
        resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = look.isLight)
    } else {
        Color.Unspecified
    }
    val disabledContentColor = if (selected) {
        stateTokens.chipDisabledSelectedContentColor
    } else {
        stateTokens.chipDisabledContentColor
    }
    val inactiveContainer = when {
        useRetroBevelContainer || useFrostedGlass || useAeroGloss || useAquaUnselectedPorcelain -> Color.Transparent
        useNestedFrostedInset -> nestedInsetFill
        forceOpaqueContainer -> look.chipInactiveContainer.copy(alpha = 1f)
        else -> look.chipInactiveContainer
    }
    val activeContainer = when {
        useRetroBevelContainer || useFrostedGlass || useAquaSelectedGel || useAeroGloss -> Color.Transparent
        useNestedFrostedInset -> look.chipActiveContainer.copy(alpha = 0.88f)
        forceOpaqueContainer -> look.chipActiveContainer.copy(alpha = 1f)
        else -> look.chipActiveContainer
    }
    val selectedContentColor = when {
        useFrostedGlass && frostedSurface != null ->
            frostedSurface.calibrateForeground(look.chipActiveContent)

        useNestedFrostedInset ->
            calibrateNestedFrostedForeground(
                rawForeground = look.chipActiveContent,
                look = look,
                colorScheme = colorScheme,
                isLight = look.isLight,
                insetColor = activeContainer,
            )

        useAquaSelectedGel && aquaSelectedGelContentColor != null ->
            aquaSelectedGelContentColor

        useAquaSelectedGel && aquaSelectedGelBase != null ->
            ColorContrast.bestOnColor(
                container = aquaSelectedGelBase.copy(alpha = 1f),
                preferred = look.chipActiveContent,
                alternate = colorScheme.onSurface,
                minRatio = ColorContrast.textFloor(stateTokens.highContrast || look.highContrast),
            )

        else -> look.chipActiveContent
    }
    val inactiveContentColor = when {
        useFrostedGlass && frostedSurface != null ->
            frostedSurface.calibrateForeground(look.chipInactiveContent)

        useNestedFrostedInset ->
            calibrateNestedFrostedForeground(
                rawForeground = look.chipInactiveContent,
                look = look,
                colorScheme = colorScheme,
                isLight = look.isLight,
                insetColor = nestedInsetFill,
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
    val disabledContainer = when {
        useRetroBevelContainer || useFrostedGlass -> Color.Transparent
        useNestedFrostedInset -> nestedInsetFill.copy(alpha = nestedInsetFill.alpha * 0.6f)
        forceOpaqueContainer -> stateTokens.chipDisabledContainerColor.copy(alpha = 1f)
        else -> stateTokens.chipDisabledContainerColor
    }
    val disabledSelectedContainer = when {
        useRetroBevelContainer || useFrostedGlass -> Color.Transparent
        useNestedFrostedInset -> stateTokens.chipDisabledSelectedContainerColor.copy(alpha = 0.65f)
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
fun resolveThemedFilterChipBorder(
    enabled: Boolean,
    selected: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
    ),
): BorderStroke? = if (look.retroControlBevel.enabled || (look.look.card == CardStyle.TONAL && !look.highContrast)) {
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

fun resolveNestedFrostedActiveChipBorderColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean = look.isLight,
): Color = calibrateNestedFrostedForeground(
    rawForeground = look.chipBorderColor,
    look = look,
    colorScheme = colorScheme,
    isLight = isLight,
    insetColor = look.chipActiveContainer.copy(alpha = 0.88f),
    minRatio = look.chromeFloor,
)

@Composable
fun resolveThemedAssistChipColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
    ),
    active: Boolean = false,
    useFrostedGlass: Boolean = false,
    forceOpaqueContainer: Boolean = false,
    useAquaSelectedGel: Boolean = false,
    aquaSelectedGelBase: Color? = null,
    aquaSelectedGelContentColor: Color? = null,
    useAquaUnselectedPorcelain: Boolean = false,
    useAeroGloss: Boolean = false,
    frostedSurface: FrostedControlSurfaceSpec? = null,
    useRetroBevelContainer: Boolean = false,
    useNestedFrostedInset: Boolean = false,
): ChipColors {
    val nestedInsetFill = if (useNestedFrostedInset) {
        resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = look.isLight)
    } else {
        Color.Unspecified
    }
    val inactiveContainer = when {
        useRetroBevelContainer || useFrostedGlass || useAeroGloss || useAquaUnselectedPorcelain -> Color.Transparent
        useNestedFrostedInset -> nestedInsetFill
        forceOpaqueContainer -> look.chipInactiveContainer.copy(alpha = 1f)
        else -> look.chipInactiveContainer
    }
    val activeContainer = when {
        useRetroBevelContainer || useFrostedGlass || useAquaSelectedGel || useAeroGloss -> Color.Transparent
        useNestedFrostedInset -> look.chipActiveContainer.copy(alpha = 0.88f)
        forceOpaqueContainer -> look.chipActiveContainer.copy(alpha = 1f)
        else -> look.chipActiveContainer
    }
    val contentColor = if (active) {
        when {
            useFrostedGlass && frostedSurface != null ->
                frostedSurface.calibrateForeground(look.chipActiveContent)

            useNestedFrostedInset ->
                calibrateNestedFrostedForeground(
                    rawForeground = look.chipActiveContent,
                    look = look,
                    colorScheme = colorScheme,
                    isLight = look.isLight,
                    insetColor = activeContainer,
                )

            useAquaSelectedGel && aquaSelectedGelContentColor != null ->
                aquaSelectedGelContentColor

            useAquaSelectedGel && aquaSelectedGelBase != null ->
                ColorContrast.bestOnColor(
                    container = aquaSelectedGelBase.copy(alpha = 1f),
                    preferred = look.chipActiveContent,
                    alternate = colorScheme.onSurface,
                    minRatio = ColorContrast.textFloor(stateTokens.highContrast || look.highContrast),
                )

            else -> look.chipActiveContent
        }
    } else {
        when {
            useFrostedGlass && frostedSurface != null ->
                frostedSurface.calibrateForeground(look.chipInactiveContent)

            useNestedFrostedInset ->
                calibrateNestedFrostedForeground(
                    rawForeground = look.chipInactiveContent,
                    look = look,
                    colorScheme = colorScheme,
                    isLight = look.isLight,
                    insetColor = nestedInsetFill,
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
                    minRatio = ColorContrast.textFloor(stateTokens.highContrast || look.highContrast),
                )
            }

            else -> look.chipInactiveContent
        }
    }
    val disabledContainerColor = if (active) {
        when {
            useRetroBevelContainer || useFrostedGlass -> Color.Transparent
            useNestedFrostedInset -> stateTokens.chipDisabledSelectedContainerColor.copy(alpha = 0.65f)
            forceOpaqueContainer -> stateTokens.chipDisabledSelectedContainerColor.copy(alpha = 1f)
            else -> stateTokens.chipDisabledSelectedContainerColor
        }
    } else {
        when {
            useRetroBevelContainer || useFrostedGlass -> Color.Transparent
            useNestedFrostedInset -> nestedInsetFill.copy(alpha = nestedInsetFill.alpha * 0.6f)
            forceOpaqueContainer -> stateTokens.chipDisabledContainerColor.copy(alpha = 1f)
            else -> stateTokens.chipDisabledContainerColor
        }
    }
    val disabledContentColor = if (active) {
        stateTokens.chipDisabledSelectedContentColor
    } else {
        stateTokens.chipDisabledContentColor
    }
    return AssistChipDefaults.assistChipColors(
        containerColor = if (active) activeContainer else inactiveContainer,
        labelColor = contentColor,
        leadingIconContentColor = contentColor,
        trailingIconContentColor = contentColor,
        disabledContainerColor = disabledContainerColor,
        disabledLabelColor = disabledContentColor,
        disabledLeadingIconContentColor = disabledContentColor,
        disabledTrailingIconContentColor = disabledContentColor,
    )
}

@Composable
fun resolveThemedAssistChipBorder(
    enabled: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
    ),
    active: Boolean = false,
): BorderStroke? = if (look.retroControlBevel.enabled || (look.look.card == CardStyle.TONAL && !look.highContrast)) {
    null
} else {
    AssistChipDefaults.assistChipBorder(
        enabled = enabled,
        borderColor = if (active) look.chipActiveContainer else look.chipBorderColor,
        disabledBorderColor = if (active) {
            stateTokens.chipDisabledSelectedBorderColor
        } else {
            stateTokens.chipDisabledBorderColor
        },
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
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val resolvedStyle = resolveThemedDividerStyle(
        look = look,
        style = style,
        highContrast = highContrast,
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
            val bevelColors = resolveEtchedDividerColors(
                isLight = lp.isLight,
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                highContrast = highContrast,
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
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val resolvedStyle = resolveThemedDividerStyle(
        look = look,
        style = style,
        highContrast = highContrast,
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
            val bevelColors = resolveEtchedDividerColors(
                isLight = lp.isLight,
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                highContrast = highContrast,
            )
            val layerThickness = (effectiveThickness / 2f).coerceAtLeast(1.dp)
            Box(modifier = modifier) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row {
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
            }
        }

        else -> VerticalDivider(
            modifier = modifier,
            thickness = effectiveThickness,
            color = effectiveColor,
        )
    }
}

const val THEMED_TAB_ROW_INDICATOR_TAG = "themed_tab_row_indicator"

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
        inAeroGlossHost = LocalAeroGlossHost.current,
    ).containerColor,
    contentColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
        inAeroGlossHost = LocalAeroGlossHost.current,
    ).contentColor,
    dividerColor: Color = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
        inAeroGlossHost = LocalAeroGlossHost.current,
    ).dividerColor,
    indicatorShape: Shape = resolveThemedTabRowStyle(
        look = LocalLinkpointLook.current,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = MaterialTheme.colorScheme,
        inAeroGlossHost = LocalAeroGlossHost.current,
    ).indicatorShape,
    scrollable: Boolean = false,
    tabs: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val isRetroBevel = look.usesRetroBevelChrome()
    val isPivot = look.look.seg == SegStyle.PIVOT
    val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
    val isFrostedSurface = look.surfaceTreatment == SurfaceTreatment.FROSTED
    val isAquaPorcelain = !isRetroBevel && look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val isGlossSurface = !isRetroBevel && look.surfaceTreatment == SurfaceTreatment.GLOSS
    val nestedInFrostedHost = isFrostedSurface && glassEnabled && inFrostedHost
    val nestedInAeroGlossHost = isGlossSurface && inAeroGlossHost
    val useFrostedGlass = isFrostedSurface && glassEnabled && !inFrostedHost && containerColor != Color.Transparent
    val useAquaPorcelainRow = isAquaPorcelain && containerColor != Color.Transparent
    val useAeroGlossRow = isGlossSurface && !inAeroGlossHost && containerColor != Color.Transparent && containerColor.alpha > 0f
    val tabRowStyle = resolveThemedTabRowStyle(
        look = look,
        inFrostedHost = inFrostedHost,
        glassEnabled = glassEnabled,
        colorScheme = cs,
        inAeroGlossHost = inAeroGlossHost,
    )
    val effectiveContainerColor = when {
        useFrostedGlass || useAeroGlossRow || useAquaPorcelainRow -> Color.Transparent

        (nestedInFrostedHost || nestedInAeroGlossHost) && containerColor != Color.Transparent -> resolveFrostedInsetContainerColor(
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
        Modifier.macAquaPorcelainSurface(
            cornerRadius = 0.dp,
            containerColor = containerColor,
            paintBaseFill = true,
        )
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
                Modifier.roundedTactileBevel(cornerRadius = 0.dp, bottomCornerRadius = 0.dp, raised = false, drawRim = false, omitBottomEdgeWhenFlat = false)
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
    val wrappedTabs: @Composable () -> Unit = when {
        useFrostedGlass -> {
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
        }

        useAeroGlossRow -> {
            {
                CompositionLocalProvider(LocalAeroGlossHost provides true) {
                    tabs()
                }
            }
        }

        else -> tabs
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
                    val indicatorHeight = tabRowStyle.indicatorHeight
                    val indicatorModifier = Modifier
                        .tabIndicatorOffset(selectedTabIndex, matchContentSize = true)
                        .testTag(THEMED_TAB_ROW_INDICATOR_TAG)
                    val resolvedIndicatorShape = if (isPivot) RectangleShape else indicatorShape
                    if (indicatorHeight != null) {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = indicatorModifier,
                            width = Dp.Unspecified,
                            height = indicatorHeight,
                            color = contentColor,
                            shape = resolvedIndicatorShape,
                        )
                    } else {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = indicatorModifier,
                            width = Dp.Unspecified,
                            color = contentColor,
                            shape = resolvedIndicatorShape,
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
                    val indicatorHeight = tabRowStyle.indicatorHeight
                    val indicatorModifier = Modifier
                        .tabIndicatorOffset(selectedTabIndex, matchContentSize = true)
                        .testTag(THEMED_TAB_ROW_INDICATOR_TAG)
                    val resolvedIndicatorShape = if (isPivot) RectangleShape else indicatorShape
                    if (indicatorHeight != null) {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = indicatorModifier,
                            width = Dp.Unspecified,
                            height = indicatorHeight,
                            color = contentColor,
                            shape = resolvedIndicatorShape,
                        )
                    } else {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = indicatorModifier,
                            width = Dp.Unspecified,
                            color = contentColor,
                            shape = resolvedIndicatorShape,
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
    val inAeroGlossHost = LocalAeroGlossHost.current
    val tabRowStyle = resolveThemedTabRowStyle(
        look = look,
        inFrostedHost = LocalFrostedBackdropHost.current,
        glassEnabled = LocalGlassEffectsEnabled.current,
        colorScheme = cs,
        inAeroGlossHost = inAeroGlossHost,
    )
    val applyAquaTabGel = !isRetroBevel &&
        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN &&
        selected &&
        enabled &&
        cs.primaryContainer.alpha > 0f
    val tabColors = resolveThemedTabColors(
        look = look,
        colorScheme = cs,
        selectedContentColor = selectedContentColor,
        unselectedContentColor = unselectedContentColor,
        tabRowContainerColor = tabRowStyle.containerColor,
        selectedContainerColor = cs.primaryContainer,
        inAeroGlossHost = inAeroGlossHost,
        specularHighlight = ColorContrast.specularHighlightFor(cs, lp),
        selected = selected,
        enabled = enabled,
    )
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
            policy = MacAquaAccessibilityPolicy.from(look, glassEnabled = LocalGlassEffectsEnabled.current),
            foreground = selectedContentColor,
            alternateForeground = cs.onSurface,
            pressed = isTabPressed,
            cornerRadius = layout.navIndicatorRadius.topStart,
        )
    } else {
        null
    }
    val effectiveSelectedContentColor = aquaGelStyle?.contentColor ?: tabColors.selectedContentColor
    val effectiveUnselectedContentColor = tabColors.unselectedContentColor
    val activeAeroTintColor = tabColors.selectedAeroTintColor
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
                                    enabled = enabled,
                                )

                        aquaGelStyle != null ->
                            Modifier
                                .clip(look.navIndicatorShape)
                                .macAquaGel(
                                    base = aquaGelStyle.base,
                                    highlight = aquaGelStyle.highlight,
                                    cornerRadius = aquaGelStyle.cornerRadius,
                                )

                        tabColors.applyAeroTabGloss ->
                            Modifier.themedAeroGlossControl(
                                tint = cs.primaryContainer,
                                shape = look.navIndicatorShape,
                                defaultCornerRadius = layout.navIndicatorRadius.topStart,
                                drawRim = true,
                            )

                        activeAeroTintColor != null ->
                            Modifier
                                .clip(look.navIndicatorShape)
                                .background(activeAeroTintColor, look.navIndicatorShape)
                                .then(
                                    tabColors.selectedAeroRimColor?.let { rimColor ->
                                        Modifier.themedBorder(
                                            color = rimColor,
                                            width = look.controlBorderWidth,
                                            shape = look.navIndicatorShape,
                                            enforceContrast = false,
                                        )
                                    } ?: Modifier,
                                )

                        else -> Modifier
                    },
                )
                .themedEnabledState(enabled, stateTokens.disabledAlpha),
            enabled = enabled,
            text = styledText,
            icon = icon,
            selectedContentColor = effectiveSelectedContentColor,
            unselectedContentColor = effectiveUnselectedContentColor,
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
