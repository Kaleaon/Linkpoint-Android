package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudRecessedOverlayBorderColor
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.hudRecessedOverlayContentColor
import app.linkpoint.viewer.ui.computeHudChipScaleTokens

/**
 * Pure, JVM-testable resolver deriving four-corner [SurfaceCornerRadii] from a non-null
 * [ThemedHudSurface] `shapeOverride`. Returns `null` when [shapeOverride] is `null` (preserving
 * the default `pack.cornerLarge` fallback) or when [shapeOverride] is neither [RectangleShape]
 * nor a [CornerBasedShape].
 */
fun resolveHudSurfaceOverrideCornerRadii(shapeOverride: Shape?): SurfaceCornerRadii? {
    if (shapeOverride == null) return null
    if (shapeOverride == RectangleShape) return SurfaceCornerRadii.Zero
    if (shapeOverride is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shapeOverride.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shapeOverride.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shapeOverride.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shapeOverride.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    return null
}

/** Internal test tag for the visible pill surface inside [ThemedHudChip]. */
const val HUD_CHIP_VISUAL_SURFACE_TEST_TAG: String = "themed_hud_chip_surface"

/** Internal test tag for the leading icon inside [ThemedHudChip]. */
const val HUD_CHIP_ICON_TEST_TAG: String = "themed_hud_chip_icon"

@Composable
fun ThemedHudChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
    role: Role = Role.Button,
    selected: Boolean? = null,
    checked: Boolean? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    recessed: Boolean = false,
    allowHairlineTab: Boolean = true,
    showLabel: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    interactionSource: MutableInteractionSource? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedBackdropHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val chipInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isStateful = selected != null || checked != null || role == Role.Tab || role == Role.RadioButton
    val isActive = checked ?: selected ?: active
    val chipScaleTokens = computeHudChipScaleTokens(
        scale = scale,
        densityTokens = resolvedLook.densityTokens,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val labelMaxLines = currentScaledControlLabelMaxLines()
    val displayLabel = when {
        resolvedLook.isCommandPromptChrome && isActive -> "> ${label.uppercase()}"
        pack.uppercaseHeaders -> label.uppercase()
        else -> label
    }
    val effectiveContentDescription = contentDescription
        ?: accessibilityLabel?.takeIf { it.isNotBlank() }
        ?: label.takeIf { (!showLabel || (resolvedLook.isCommandPromptChrome && isActive)) && it.isNotBlank() }
    val semanticsModifier = if (effectiveContentDescription != null || stateDescription != null) {
        Modifier.semantics(mergeDescendants = true) {
            if (effectiveContentDescription != null) this.contentDescription = effectiveContentDescription
            if (stateDescription != null) this.stateDescription = stateDescription
        }
    } else {
        Modifier
    }
    if (showLabel && onLongClick == null && !resolvedLook.chipsEnabled && !recessed && allowHairlineTab && checked == null && (role == Role.Tab || role == Role.RadioButton || selected != null)) {
        val hairlineTokens = resolveHairlineChipTabTokens(
            selected = isActive,
            enabled = enabled,
            look = resolvedLook,
            colorScheme = cs,
            highContrast = highContrast,
            stateTokens = stateTokens,
            accent = accent.takeIf { it != cs.primary },
        )
        ThemedHairlineChipTab(
            onClick = onClick,
            label = {
                ThemedHudChipLabelText(
                    text = displayLabel,
                    style = chipScaleTokens.scaleTextStyle(LocalTextStyle.current).copy(
                        fontFamily = resolvedLook.hudChipLabelFontFamily,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        letterSpacing = resolvedLook.hudChipLabelLetterSpacing,
                    ),
                    maxLines = labelMaxLines,
                    clearSemantics = !accessibilityLabel.isNullOrBlank(),
                )
            },
            modifier = modifier
                .defaultMinSize(minWidth = chipScaleTokens.touchTargetMinSize),
            selected = isActive,
            enabled = enabled,
            playInteractionSound = playInteractionSound,
            leadingIcon = icon?.let { iconVector ->
                {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = hairlineTokens.contentColor,
                        modifier = Modifier
                            .size(chipScaleTokens.labeledIconSize)
                            .testTag(HUD_CHIP_ICON_TEST_TAG),
                    )
                }
            },
            interactionSource = chipInteractionSource,
            tokens = hairlineTokens,
            minTouchTarget = chipScaleTokens.touchTargetMinSize,
            horizontalPadding = chipScaleTokens.horizontalPadding,
            verticalPadding = chipScaleTokens.verticalPadding,
            trailingContent = trailingContent,
            role = role,
            sound = if (role == Role.Tab) UiInteractionSound.TAB_SWITCH else UiInteractionSound.SELECTION_TICK,
            suppressSoundWhenSelected = role == Role.Tab,
            semanticsModifier = semanticsModifier,
        )
        return
    }
    val showStatefulActiveCue = isStateful && isActive
    val resolvedShape: Shape = shape ?: resolvedLook.chipShape
    val recessedColors = if (recessed) {
        cs.hudRecessedOverlayColors(resolvedLook, glassEnabled = glassEnabled)
    } else {
        null
    }
    val (fg, baseBg) = if (recessedColors != null) {
        val recessedFg = if (isActive) {
            cs.hudRecessedOverlayContentColor(
                look = resolvedLook,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.content
        }
        recessedFg to recessedColors.surface
    } else {
        hudChipColors(
            active = isActive,
            accent = accent,
            navChrome = pack.navChrome,
            colorScheme = cs,
            extra = lp,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val activeCueColor = hudChipActiveBorderColor(
        accent = accent,
        navChrome = pack.navChrome,
        colorScheme = cs,
        extra = lp,
        highContrast = highContrast,
    )
    val effectiveBg = if (recessedColors != null) {
        if (enabled) recessedColors.surface else stateTokens.hudDisabledContainerColor
    } else {
        hudChipBackgroundColor(
            pack = pack,
            isActive = isActive,
            enabled = enabled,
            activeBaseBg = baseBg,
            resolvedLook = resolvedLook,
            colorScheme = cs,
            glassEnabled = glassEnabled,
            inFrostedBackdropHost = inFrostedBackdropHost,
            highContrast = highContrast,
            stateTokens = stateTokens,
            inAeroGlossHost = inAeroGlossHost,
        )
    }
    val chipBorderColors = if (recessedColors != null) {
        val color = if (showStatefulActiveCue) {
            cs.hudRecessedOverlayBorderColor(
                look = resolvedLook,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.border
        }
        HudChipBorderColors(borderColor = color)
    } else {
        hudChipBorderColors(
            active = isActive,
            accent = accent,
            navChrome = pack.navChrome,
            colorScheme = cs,
            extra = lp,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val chipBorderColor = chipBorderColors.borderColor
    val border = if (recessedColors != null) {
        resolvedLook.borderStroke(
            color = chipBorderColor,
            width = resolvedLook.hudOverlayBorderWidth,
        )
    } else {
        hudChipBorder(
            showStatefulActiveCue = showStatefulActiveCue,
            navChrome = pack.navChrome,
            resolvedLook = resolvedLook,
            chipBorderColor = chipBorderColor,
            activeCueColor = activeCueColor,
        )
    }
    val disabledBorderColor = when {
        recessedColors != null -> stateTokens.hudDisabledBorderColor
        showStatefulActiveCue && pack.navChrome != NavChrome.TOP_PIVOT -> stateTokens.chipDisabledSelectedBorderColor
        else -> stateTokens.chipDisabledBorderColor
    }
    val effectiveBorder = if (enabled || border == null) {
        border
    } else {
        resolvedLook.borderStroke(
            color = disabledBorderColor,
            width = border.width,
        )
    }
    val effectiveSeparatorBorder = if (recessedColors == null) {
        hudChipDualRingSeparatorBorder(
            enabled = enabled,
            showStatefulActiveCue = showStatefulActiveCue,
            navChrome = pack.navChrome,
            resolvedLook = resolvedLook,
            effectiveBorder = effectiveBorder,
            separatorColor = chipBorderColors.separatorColor,
        )
    } else {
        null
    }
    val topPivotBarModifier = if (showStatefulActiveCue && pack.navChrome == NavChrome.TOP_PIVOT) {
        val barHeight = hudChipActiveCueThickness(NavChrome.TOP_PIVOT)
        val barColor = if (enabled) activeCueColor else stateTokens.chipDisabledSelectedBorderColor
        Modifier.drawWithContent {
            drawContent()
            val px = barHeight.toPx()
            drawRect(
                color = barColor,
                topLeft = Offset(0f, size.height - px),
                size = Size(size.width, px),
            )
        }
    } else {
        Modifier
    }
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val hapticClick = {
        if (enabled) {
            performHaptic(
                if (isStateful) {
                    HapticEffect.SELECTION_TICK
                } else {
                    HapticEffect.CHIP_TAP
                },
            )
            if (playInteractionSound) {
                when {
                    checked != null -> LinkpointUiAudio.performToggle(performUiAudio, !checked)
                    role == Role.Tab -> if (!isActive) performUiAudio(UiInteractionSound.TAB_SWITCH)
                    isStateful -> performUiAudio(UiInteractionSound.SELECTION_TICK)
                    else -> performUiAudio(UiInteractionSound.BUTTON_TAP)
                }
            }
            onClick()
        }
    }
    val interactionIndication = LocalIndication.current
    val interactionModifier = when {
        onLongClick != null -> Modifier.audioCombinedClickable(
            onClickLabel = contentDescription?.takeIf { it.isNotBlank() } ?: label,
            enabled = enabled,
            role = role,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            sound = null, // ui-audio-primitive: ThemedHudChip dispatches semantic chip audio in hapticClick
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            onClick = hapticClick,
        )

        checked != null -> Modifier.audioToggleable(
            value = checked,
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            role = if (role == Role.Button) Role.Checkbox else role,
            sound = { null },
            onValueChange = { hapticClick() },
        )

        selected != null || role == Role.Tab || role == Role.RadioButton -> Modifier.audioSelectable(
            selected = isActive,
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            sound = null, // ui-audio-primitive: ThemedHudChip dispatches semantic chip audio in hapticClick
            onClick = hapticClick,
            role = role,
        )

        else -> Modifier.audioClickable(
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            sound = null, // ui-audio-primitive: ThemedHudChip dispatches semantic chip audio in hapticClick
            onClick = hapticClick,
            role = role,
        )
    }
    val macAquaChipGel = if (!recessed && pack.navChrome == NavChrome.MAC_AQUA && isActive) {
        val macAquaCornerRadius = resolveMacAquaHudChipCornerRadius(resolvedShape)
        resolveMacAquaHudChipGel(
            accent = accent,
            preferredForeground = fg,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            enabled = enabled,
            highContrast = highContrast,
            glassEnabled = glassEnabled,
            cornerRadius = macAquaCornerRadius,
        )
    } else {
        null
    }
    val effectiveFg = macAquaChipGel?.contentColor
        ?: if (enabled) {
            fg
        } else {
            stateTokens.hudDisabledContentColor
        }
    val skeuomorphChipElevation = if (
        !recessed &&
        pack.navChrome == NavChrome.SKEUOMORPH &&
        enabled &&
        !highContrast &&
        !resolvedLook.highContrast &&
        resolvedLook.cardElevation > 0.dp
    ) {
        if (isActive) {
            (resolvedLook.cardElevation * 0.35f).coerceAtLeast(1.dp)
        } else {
            resolvedLook.cardElevation
        }
    } else {
        0.dp
    }
    val chipBorderPolicy = resolveHudChipBorderPolicy(
        pack = pack,
        isActive = isActive,
        effectiveBorder = effectiveBorder,
        glassEnabled = glassEnabled && !recessed,
        inFrostedBackdropHost = inFrostedBackdropHost,
        highContrast = highContrast,
        separatorBorder = effectiveSeparatorBorder,
    )
    val isFrostedChip = !recessed &&
        resolvedLook.surfaceTreatment == SurfaceTreatment.FROSTED &&
        !isActive &&
        glassEnabled &&
        !inFrostedBackdropHost
    val frostedChipCornerRadii = if (isFrostedChip) {
        resolveHudChipFrostedCornerRadii(pack = pack, shape = resolvedShape)
    } else {
        null
    }
    val frostedChipAlpha = hudChipFrostedGlassAlpha(
        enabled = enabled,
        hudOverlaySurfaceAlpha = resolvedLook.hudOverlaySurfaceAlpha,
    )
    val skinSurfaceModifier = when {
        isFrostedChip -> Modifier

        resolvedLook.retroControlBevel.enabled ->
            Modifier.retroBevelChrome(
                look = resolvedLook,
                polarity = if (enabled) {
                    rememberRetroBevelPolarity(
                        look = resolvedLook,
                        interactionSource = chipInteractionSource,
                        selectedOrChecked = isActive,
                    )
                } else {
                    resolveRetroBevelPolarity(selectedOrChecked = isActive)
                },
            )

        !recessed && pack.navChrome == NavChrome.SKEUOMORPH -> {
            val bevelCornerRadii = resolveHudChipGlossCornerRadii(pack = pack, shape = resolvedShape)
            val bevelRaised = rememberSkeuomorphBevelRaised(
                look = resolvedLook,
                interactionSource = chipInteractionSource,
                selectedOrActive = isActive,
                enabled = enabled,
            )
            Modifier
                .then(
                    if (skeuomorphChipElevation > 0.dp) {
                        Modifier.shadow(
                            elevation = skeuomorphChipElevation,
                            shape = resolvedShape,
                            clip = false,
                        )
                    } else {
                        Modifier
                    },
                )
                .roundedTactileBevel(
                    cornerRadius = bevelCornerRadii.topStart,
                    raised = bevelRaised,
                    drawRim = chipBorderPolicy.modifierBorder == null,
                    cornerRadii = bevelCornerRadii,
                    enabled = enabled,
                )
        }

        macAquaChipGel != null ->
            Modifier
                .clip(resolvedShape)
                .macAquaGel(
                    base = macAquaChipGel.base,
                    highlight = macAquaChipGel.highlight,
                    cornerRadius = macAquaChipGel.cornerRadius,
                )

        else -> Modifier
    }
    val aeroGlossModifier = if (!recessed && resolvedLook.surfaceTreatment == SurfaceTreatment.GLOSS && !inAeroGlossHost) {
        val aeroBaseTint = if (isActive) baseBg else cs.surfaceContainerHigh
        val glossCornerRadii = resolveHudChipGlossCornerRadii(pack = pack, shape = resolvedShape)
        Modifier.frutigerAeroGloss(
            cornerRadius = glossCornerRadii.topStart,
            tint = if (enabled) aeroBaseTint else stateTokens.hudDisabledContainerColor.copy(alpha = 1f),
            drawRim = chipBorderPolicy.modifierBorder == null,
            cornerRadii = glossCornerRadii,
        )
    } else {
        Modifier
    }
    val drawInteractiveBorder = pack.navChrome != NavChrome.TOP_PIVOT &&
        !resolvedLook.retroControlBevel.enabled &&
        !resolvedLook.usesRetroBevelChrome() &&
        !resolvedLook.usesSkeuomorphTactileBevel()
    val outerInteractiveModifier = modifier
        .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
        .then(semanticsModifier)
        .then(interactionModifier)
        .minimumInteractiveComponentSize()
        .defaultMinSize(
            minWidth = chipScaleTokens.touchTargetMinSize,
            minHeight = chipScaleTokens.touchTargetMinSize,
        )
    val separateTouchTargetFromVisualPill = chipScaleTokens.visualPillMinHeight < chipScaleTokens.touchTargetMinSize
    val scaledLabelStyle = chipScaleTokens.scaleTextStyle(MaterialTheme.typography.labelMedium).copy(
        fontFamily = resolvedLook.hudChipLabelFontFamily,
        fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
        letterSpacing = resolvedLook.hudChipLabelLetterSpacing,
    )
    val pillContent: @Composable (Modifier) -> Unit = { hostModifier ->
        ThemedFrostedGlassHost(
            active = isFrostedChip,
            cornerRadius = frostedChipCornerRadii?.topStart ?: 22.dp,
            glassAlpha = frostedChipAlpha,
            refractionStrength = 0.8f,
            containerTint = cs.surfaceContainerHigh,
            rawContentColor = effectiveFg,
            borderColor = chipBorderPolicy.rimBorderColor,
            rimWidth = chipBorderPolicy.rimBorderWidth,
            cornerRadii = frostedChipCornerRadii,
            modifier = hostModifier.then(skinSurfaceModifier),
        ) {
            val chipFg = if (isFrostedChip) LocalContentColor.current else effectiveFg
            Row(
                modifier = Modifier
                    .testTag(HUD_CHIP_VISUAL_SURFACE_TEST_TAG)
                    .clip(resolvedShape)
                    .then(aeroGlossModifier)
                    .then(
                        if (effectiveBg != Color.Transparent) {
                            Modifier.background(effectiveBg, resolvedShape)
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        chipBorderPolicy.modifierBorder?.let { modifierBorder ->
                            val separatorBorder = chipBorderPolicy.separatorBorder
                            if (separatorBorder != null) {
                                // Modifier.border draws after drawContent(), so the outer stroke comes
                                // first in the chain and paints over the outer half of the wider inner
                                // separator stroke (matching lcarsActivePrimaryBorderModifier).
                                Modifier
                                    .themedBorder(
                                        border = modifierBorder,
                                        shape = resolvedShape,
                                        enforceContrast = false,
                                    )
                                    .themedBorder(
                                        border = separatorBorder,
                                        shape = resolvedShape,
                                        enforceContrast = false,
                                    )
                            } else {
                                Modifier.themedBorder(border = modifierBorder, shape = resolvedShape)
                            }
                        } ?: Modifier,
                    )
                    .then(topPivotBarModifier)
                    .themedInteractiveState(
                        interactionSource = chipInteractionSource,
                        enabled = enabled,
                        shape = resolvedShape,
                        pointerIcon = PointerIcon.Hand,
                        stateTokens = stateTokens,
                        borderWidth = resolvedLook.controlBorderWidth,
                        drawBorder = drawInteractiveBorder,
                    )
                    .padding(
                        horizontal = chipScaleTokens.horizontalPadding,
                        vertical = chipScaleTokens.verticalPadding,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    chipScaleTokens.iconGap,
                    Alignment.CenterHorizontally,
                ),
            ) {
                if (pack.navChrome == NavChrome.WINAMP_CLASSIC) {
                    Box(
                        modifier = Modifier
                            .size(chipScaleTokens.winampLedSize)
                            .clip(resolvedLook.hudStatusIndicatorShape)
                            .background(
                                when {
                                    isActive -> chipFg
                                    enabled -> stateTokens.switchUncheckedLedIndicatorColor
                                    else -> stateTokens.hudDisabledBorderColor
                                },
                            ),
                    )
                }
                if (showStatefulActiveCue && showLabel) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier
                            .size(chipScaleTokens.activeConfirmationIconSize)
                            .testTag(HUD_CHIP_ICON_TEST_TAG),
                    )
                } else if (icon != null) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier
                            .size(
                                if (showLabel) {
                                    chipScaleTokens.labeledIconSize
                                } else {
                                    chipScaleTokens.iconOnlySize
                                },
                            )
                            .testTag(HUD_CHIP_ICON_TEST_TAG),
                    )
                } else if (showStatefulActiveCue) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier
                            .size(chipScaleTokens.activeConfirmationIconSize)
                            .testTag(HUD_CHIP_ICON_TEST_TAG),
                    )
                }
                if (showLabel) {
                    ThemedHudChipLabelText(
                        text = displayLabel,
                        style = scaledLabelStyle,
                        color = chipFg,
                        maxLines = labelMaxLines,
                        clearSemantics = !accessibilityLabel.isNullOrBlank(),
                        modifier = if (trailingContent != null) Modifier.weight(1f, fill = false) else Modifier,
                    )
                }
                if (trailingContent != null) {
                    CompositionLocalProvider(LocalContentColor provides chipFg) {
                        trailingContent()
                    }
                }
            }
        }
    }
    CompositionLocalProvider(LocalFocusRingShape provides resolvedShape) {
        if (separateTouchTargetFromVisualPill) {
            Box(
                modifier = outerInteractiveModifier,
                contentAlignment = Alignment.Center,
            ) {
                pillContent(
                    Modifier.defaultMinSize(
                        minWidth = chipScaleTokens.visualPillMinHeight,
                        minHeight = chipScaleTokens.visualPillMinHeight,
                    ),
                )
            }
        } else {
            pillContent(outerInteractiveModifier)
        }
    }
}

@Composable
private fun ThemedHudChipLabelText(
    text: String,
    style: TextStyle,
    maxLines: Int,
    clearSemantics: Boolean,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    Text(
        text = text,
        style = style,
        color = color,
        maxLines = maxLines,
        softWrap = true,
        overflow = TextOverflow.Ellipsis,
        modifier = if (clearSemantics) modifier.clearAndSetSemantics {} else modifier,
    )
}
