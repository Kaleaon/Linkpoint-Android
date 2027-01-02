package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator

/**
 * Semantic look-driven card surface reading [LocalLinkpointLook] for shape, surface color,
 * WCAG-verified content color, border, elevation, start accent bar (`CAP` / `FLAT` / accented `SOFT`),
 * top hairline rule (`RULE`), and bottom hairline rule (`QUIET`).
 *
 * When [onClick] is supplied, guarantees >= 48dp touch target height and TalkBack semantics
 * using [role] (defaulting to `Role.Button`).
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
    role: Role = Role.Button,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val parentTonalTier = LocalTonalContainerTier.current
    val parentHostBackdrop = LocalThemedSurfaceBackdropColor.current
    val resolvedShape = shape ?: look.cardShape
    val resolvedContainer = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
    )
    val childTonalTier = resolveThemedSurfaceChildTonalTier(
        look = look,
        colorScheme = cs,
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
        resolvedContainerColor = resolvedContainer,
        parentTonalTier = parentTonalTier,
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
        inAeroGlossHost = inAeroGlossHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
    )
    val becomesFrostedHost = look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val nestedInAeroGlossHost = inAeroGlossHost &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
    val becomesAeroGlossHost = look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !nestedInAeroGlossHost &&
        resolvedContainer != Color.Transparent
    val resolvedContent = contentColor ?: if (becomesFrostedHost || nestedInFrostedHost) {
        look.liquidGlassForeground
    } else if ((containerColor == null || resolvedContainer != containerColor) && resolvedContainer != look.cardSurface && resolvedContainer != Color.Transparent) {
        val contrastBg = if (resolvedContainer.alpha < 1f) {
            resolvedContainer.compositeOver(cs.surface)
        } else {
            resolvedContainer
        }
        ColorContrast.ensureMinContrast(
            fg = look.cardContentColor,
            bg = contrastBg,
            minRatio = look.textFloor,
        )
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
        hostBackdropColor = parentHostBackdrop,
    )
    val topRuleWidth = ruleStyle.topRuleWidth
    val bottomRuleWidth = ruleStyle.bottomRuleWidth
    val ruleColor = ruleStyle.ruleColor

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
            minTextContrast = look.textFloor,
            minChromeContrast = look.chromeFloor,
            linkpointColors = lp,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val glossedCardSpec = if (
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        resolvedContainer != Color.Transparent
    ) {
        val glossBase = resolveFrutigerAeroGlossBase(resolvedContainer, glassEnabled)
        resolveGlossedSurfaceTreatment(
            resolvedContainer = glossBase,
            colorScheme = cs,
            specularHighlight = ColorContrast.specularHighlightFor(cs, lp),
            rawContentColor = resolvedContent,
            containerAlpha = glossBase.alpha,
            minTextContrast = look.textFloor,
            linkpointColors = lp,
        )
    } else {
        null
    }
    val effectiveCardContent = frostedCardSpec?.contentColor ?: glossedCardSpec?.contentColor ?: resolvedContent
    val clickInteractionSource = if (onClick != null) {
        remember { MutableInteractionSource() }
    } else {
        null
    }
    val isPressed = if (
        clickInteractionSource != null &&
        (look.usesRetroBevelChrome() || look.usesSkeuomorphTactileBevel())
    ) {
        clickInteractionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val cardTreatmentModifier = if (!nestedInFrostedHost && !nestedInAeroGlossHost) {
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
            glossRimBorderColor = surfacePolicy.glossRimBorderColor,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = look.paletteOverlayBlendMode,
            isSharpBevel = LookResolver.isSharpBevel(layout),
            bottomCornerRadius = effectiveBottomCornerRadius,
            drawRim = surfacePolicy.surfaceBorder == null,
            doubleBevel = look.retroControlBevel.doubleBevel,
            bevelRaised = !isPressed,
            cornerRadii = asymmetricCornerRadii,
            minChromeContrast = look.chromeFloor,
            bevelInset = if (LookResolver.isSharpBevel(layout)) surfacePolicy.surfaceBorder?.width ?: 0.dp else 0.dp,
        )
    } else {
        Modifier
    }

    val containerContrastColor = resolveThemedContainerContrastColor(
        containerColor = resolvedContainer,
        colorScheme = cs,
    )
    val containerBackgroundColor = if (containerContrastColor != null) resolvedContainer else null
    val effectiveHostBackdrop = resolveEffectiveHostBackdropColor(
        containerColor = resolvedContainer,
        parentBackdropColor = parentHostBackdrop,
        fallbackSurface = cs.surface,
    )
    val drawnAccentColor = resolveThemedCardAccentBarDrawColor(
        accentColor = resolvedAccentColor,
        look = look,
        containerColor = resolvedContainer,
        colorScheme = cs,
        hostBackdropColor = parentHostBackdrop,
        frostedCardSpec = frostedCardSpec,
    )
    val effectiveAccentWidth = if (accentWidth > 0.dp && drawnAccentColor != Color.Transparent) {
        accentWidth
    } else {
        0.dp
    }
    val decorationModifier = Modifier.drawWithContent {
        drawContent()
        if (effectiveAccentWidth > 0.dp && drawnAccentColor != Color.Transparent) {
            val barPx = effectiveAccentWidth.toPx()
            val xOffset = if (layoutDirection == LayoutDirection.Rtl) size.width - barPx else 0f
            drawRect(
                color = drawnAccentColor,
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
                val outline = resolvedShape.createOutline(
                    size = Size(insetWidth, insetHeight),
                    layoutDirection = layoutDirection,
                    density = this,
                )
                translate(left = halfStroke, top = halfStroke) {
                    drawOutline(
                        outline = outline,
                        color = resolvedAccentOutlineColor,
                        style = Stroke(width = strokePx),
                    )
                }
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

    val body: @Composable () -> Unit = {
        FrostedSurfaceContentTheme(frostedSpec = frostedCardSpec, colorScheme = cs) {
            GlossedSurfaceContentTheme(glossedSpec = glossedCardSpec, colorScheme = cs) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(cardTreatmentModifier)
                        .then(decorationModifier)
                        .padding(start = effectiveAccentWidth)
                        .padding(resolvedContentPadding),
                ) {
                    when {
                        becomesFrostedHost -> {
                            CompositionLocalProvider(
                                LocalFrostedBackdropHost provides true,
                                LocalContentColor provides effectiveCardContent,
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }

                        becomesAeroGlossHost -> {
                            CompositionLocalProvider(
                                LocalAeroGlossHost provides true,
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }

                        else -> {
                            CompositionLocalProvider(
                                LocalThemedContainerContrastColor provides containerContrastColor,
                                LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                LocalTonalContainerTier provides childTonalTier,
                            ) {
                                content()
                            }
                        }
                    }
                }
            }
        }
    }

    if (onClick != null && clickInteractionSource != null) {
        val performUiAudio = rememberUiAudioPerformer()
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
                    .themedInteractiveState(interactionSource = clickInteractionSource, shape = resolvedShape)
                    .linkpointFocusRingIndicator(clickInteractionSource)
                    .semantics { this.role = role },
                shape = resolvedShape,
                color = surfacePolicy.surfaceColor,
                contentColor = effectiveCardContent,
                tonalElevation = surfacePolicy.tonalElevation,
                shadowElevation = surfacePolicy.shadowElevation,
                border = surfacePolicy.surfaceBorder,
                interactionSource = clickInteractionSource,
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
    allowBorderlessInBrutalist: Boolean = false,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    applySurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    allowTacticalFrame: Boolean = true,
    showTacticalChevronNotches: Boolean = false,
    frameModifier: Modifier = Modifier,
    selected: Boolean = false,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val parentTonalTier = LocalTonalContainerTier.current
    val parentHostBackdrop = LocalThemedSurfaceBackdropColor.current
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val bevelRaised = rememberBevelRaised(
        look = look,
        interactionSource = resolvedInteractionSource,
        selectedOrActive = selected,
        enabled = enabled,
    )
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
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = applySurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
        allowTacticalFrame = allowTacticalFrame,
    )
    val childTonalTier = resolveThemedSurfaceChildTonalTier(
        look = look,
        colorScheme = cs,
        role = role,
        containerColor = color,
        resolvedContainerColor = style.containerColor,
        parentTonalTier = parentTonalTier,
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
        hostBackdropColor = parentHostBackdrop,
    )
    val ruleDecorationModifier = Modifier.themedSurfaceRuleDecoration(ruleStyle)
    val becomesFrostedHost = applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val nestedInAeroGlossHost = inAeroGlossHost &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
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
    val becomesAeroGlossHost = applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !nestedInAeroGlossHost &&
        resolvedTreatmentContainer != Color.Transparent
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
            minTextContrast = look.textFloor,
            minChromeContrast = look.chromeFloor,
            linkpointColors = lp,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val glossedClickableSpec = if (
        applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        resolvedTreatmentContainer != Color.Transparent
    ) {
        val glossBase = resolveFrutigerAeroGlossBase(resolvedTreatmentContainer, glassEnabled)
        resolveGlossedSurfaceTreatment(
            resolvedContainer = glossBase,
            colorScheme = cs,
            specularHighlight = ColorContrast.specularHighlightFor(cs, lp),
            rawContentColor = effectiveContentColor,
            containerAlpha = glossBase.alpha,
            minTextContrast = look.textFloor,
            linkpointColors = lp,
        )
    } else {
        null
    }
    val resolvedSurfaceColors = resolveThemedSurfaceColorsForBackdrop(
        enabled = enabled,
        surfaceColor = surfacePolicy.surfaceColor,
        contentColor = frostedClickableSpec?.contentColor ?: glossedClickableSpec?.contentColor ?: effectiveContentColor,
        border = surfacePolicy.surfaceBorder,
        highContrast = highContrast,
        resolvedTreatmentContainer = resolvedTreatmentContainer,
        fallbackSurface = cs.surface,
    )
    val cornerGeometry = resolveThemedSurfaceCornerGeometry(
        shape = style.shape,
        role = role,
        layout = layout,
    )
    val containerContrastColor = resolveThemedContainerContrastColor(
        containerColor = style.containerColor,
        colorScheme = cs,
    )
    val containerBackgroundColor = if (containerContrastColor != null) style.containerColor else null
    val sizedModifier = modifier
        .themedClickableSurfaceInteractiveModifier(
            look = look,
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = style.shape,
            stateTokens = stateTokens,
        )
        .then(frameModifier)
        .themedViewportOverlayTacticalFrame(
            look = look,
            layout = layout,
            role = role,
            allowTacticalFrame = allowTacticalFrame,
            showTacticalChevronNotches = showTacticalChevronNotches,
            containerColor = resolvedTreatmentContainer,
            colorScheme = cs,
            cornerGeometry = cornerGeometry,
            highContrast = highContrast,
        )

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
                val treatmentModifier = if (applySurfaceTreatment && !nestedInFrostedHost && !nestedInAeroGlossHost) {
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
                        glossRimBorderColor = surfacePolicy.glossRimBorderColor,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        isSharpBevel = LookResolver.isSharpBevel(layout),
                        bottomCornerRadius = cornerGeometry.effectiveBottomCornerRadius,
                        drawRim = resolvedSurfaceColors.border == null,
                        cornerRadii = cornerGeometry.asymmetricCornerRadii,
                        doubleBevel = look.retroControlBevel.doubleBevel,
                        bevelRaised = bevelRaised,
                        enabled = enabled,
                        minChromeContrast = look.chromeFloor,
                        bevelInset = if (LookResolver.isSharpBevel(layout)) resolvedSurfaceColors.border?.width ?: 0.dp else 0.dp,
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
                        GlossedSurfaceContentTheme(glossedSpec = glossedClickableSpec, colorScheme = cs) {
                            val effectiveHostBackdrop = resolveEffectiveHostBackdropColor(
                                containerColor = resolvedTreatmentContainer,
                                parentBackdropColor = parentHostBackdrop,
                                fallbackSurface = cs.surface,
                            )
                            when {
                                becomesFrostedHost -> {
                                    CompositionLocalProvider(
                                        LocalFrostedBackdropHost provides true,
                                        LocalContentColor provides resolvedSurfaceColors.contentColor,
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }

                                becomesAeroGlossHost -> {
                                    CompositionLocalProvider(
                                        LocalAeroGlossHost provides true,
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }

                                else -> {
                                    CompositionLocalProvider(
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}

/**
 * Focus-ring-aware, look-driven wrapper around Material 3 toggleable [Surface].
 *
 * Mirrors [ThemedClickableSurface] while computing [rememberBevelRaised] from both pressed and
 * [checked] states so retro bevel packs (such as Windows 95 Classic) render raised bevels at rest
 * and sunken bevels while pressed or toggled on. Suppresses conflicting flat borders under retro
 * bevel chrome and attaches a single [Modifier.linkpointFocusRingIndicator] without pairing
 * `LocalIndication.current`.
 */
@Composable
fun ThemedToggleableSurface(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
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
    allowBorderlessInBrutalist: Boolean = false,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    applySurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    allowTacticalFrame: Boolean = true,
    showTacticalChevronNotches: Boolean = false,
    semanticRole: Role? = null,
    onClickLabel: String? = null,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val inAeroGlossHost = LocalAeroGlossHost.current
    val parentTonalTier = LocalTonalContainerTier.current
    val parentHostBackdrop = LocalThemedSurfaceBackdropColor.current
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val performUiAudio = rememberUiAudioPerformer()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val bevelRaised = rememberBevelRaised(
        look = look,
        interactionSource = resolvedInteractionSource,
        selectedOrActive = checked,
        enabled = enabled,
    )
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
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = applySurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
        allowTacticalFrame = allowTacticalFrame,
    )
    val childTonalTier = resolveThemedSurfaceChildTonalTier(
        look = look,
        colorScheme = cs,
        role = role,
        containerColor = color,
        resolvedContainerColor = style.containerColor,
        parentTonalTier = parentTonalTier,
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
        hostBackdropColor = parentHostBackdrop,
    )
    val ruleDecorationModifier = Modifier.themedSurfaceRuleDecoration(ruleStyle)
    val becomesFrostedHost = applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        surfacePolicy.useShaderBackdrop &&
        glassEnabled
    val nestedInFrostedHost = inFrostedHost &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled
    val nestedInAeroGlossHost = inAeroGlossHost &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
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
    val becomesAeroGlossHost = applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !nestedInAeroGlossHost &&
        resolvedTreatmentContainer != Color.Transparent
    val frostedToggleableSpec = if (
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
            minTextContrast = look.textFloor,
            minChromeContrast = look.chromeFloor,
            linkpointColors = lp,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val glossedToggleableSpec = if (
        applySurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        resolvedTreatmentContainer != Color.Transparent
    ) {
        val glossBase = resolveFrutigerAeroGlossBase(resolvedTreatmentContainer, glassEnabled)
        resolveGlossedSurfaceTreatment(
            resolvedContainer = glossBase,
            colorScheme = cs,
            specularHighlight = ColorContrast.specularHighlightFor(cs, lp),
            rawContentColor = effectiveContentColor,
            containerAlpha = glossBase.alpha,
            minTextContrast = look.textFloor,
            linkpointColors = lp,
        )
    } else {
        null
    }
    val resolvedSurfaceColors = resolveThemedSurfaceColorsForBackdrop(
        enabled = enabled,
        surfaceColor = surfacePolicy.surfaceColor,
        contentColor = frostedToggleableSpec?.contentColor ?: glossedToggleableSpec?.contentColor ?: effectiveContentColor,
        border = surfacePolicy.surfaceBorder,
        highContrast = highContrast,
        resolvedTreatmentContainer = resolvedTreatmentContainer,
        fallbackSurface = cs.surface,
    )
    val cornerGeometry = resolveThemedSurfaceCornerGeometry(
        shape = style.shape,
        role = role,
        layout = layout,
    )
    val containerContrastColor = resolveThemedContainerContrastColor(
        containerColor = style.containerColor,
        colorScheme = cs,
    )
    val containerBackgroundColor = if (containerContrastColor != null) style.containerColor else null
    val semanticsModifier = if (semanticRole != null || onClickLabel != null) {
        Modifier.semantics {
            if (semanticRole != null) {
                this.role = semanticRole
            }
            if (onClickLabel != null) {
                onClick(label = onClickLabel, action = null)
            }
        }
    } else {
        Modifier
    }
    val sizedModifier = modifier
        .then(semanticsModifier)
        .themedClickableSurfaceInteractiveModifier(
            look = look,
            interactionSource = resolvedInteractionSource,
            enabled = enabled,
            shape = style.shape,
            stateTokens = stateTokens,
        )
        .themedViewportOverlayTacticalFrame(
            look = look,
            layout = layout,
            role = role,
            allowTacticalFrame = allowTacticalFrame,
            showTacticalChevronNotches = showTacticalChevronNotches,
            containerColor = resolvedTreatmentContainer,
            colorScheme = cs,
            cornerGeometry = cornerGeometry,
            highContrast = highContrast,
        )

    CompositionLocalProvider(LocalFocusRingShape provides style.shape) {
        // ui-audio-primitive: ThemedToggleableSurface wraps toggleable Surface with UI audio
        Surface(
            checked = checked,
            onCheckedChange = { nextChecked ->
                if (playInteractionSound) {
                    LinkpointUiAudio.performToggle(performUiAudio, nextChecked)
                }
                onCheckedChange(nextChecked)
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
                val treatmentModifier = if (applySurfaceTreatment && !nestedInFrostedHost && !nestedInAeroGlossHost) {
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
                        glossRimBorderColor = surfacePolicy.glossRimBorderColor,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        isSharpBevel = LookResolver.isSharpBevel(layout),
                        bottomCornerRadius = cornerGeometry.effectiveBottomCornerRadius,
                        drawRim = resolvedSurfaceColors.border == null,
                        cornerRadii = cornerGeometry.asymmetricCornerRadii,
                        doubleBevel = look.retroControlBevel.doubleBevel,
                        bevelRaised = bevelRaised,
                        enabled = enabled,
                        minChromeContrast = look.chromeFloor,
                        bevelInset = if (LookResolver.isSharpBevel(layout)) resolvedSurfaceColors.border?.width ?: 0.dp else 0.dp,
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
                    FrostedSurfaceContentTheme(frostedSpec = frostedToggleableSpec, colorScheme = cs) {
                        GlossedSurfaceContentTheme(glossedSpec = glossedToggleableSpec, colorScheme = cs) {
                            val effectiveHostBackdrop = resolveEffectiveHostBackdropColor(
                                containerColor = resolvedTreatmentContainer,
                                parentBackdropColor = parentHostBackdrop,
                                fallbackSurface = cs.surface,
                            )
                            when {
                                becomesFrostedHost -> {
                                    CompositionLocalProvider(
                                        LocalFrostedBackdropHost provides true,
                                        LocalContentColor provides resolvedSurfaceColors.contentColor,
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }

                                becomesAeroGlossHost -> {
                                    CompositionLocalProvider(
                                        LocalAeroGlossHost provides true,
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }

                                else -> {
                                    CompositionLocalProvider(
                                        LocalFocusRingShape provides look.tileShape,
                                        LocalThemedContainerContrastColor provides containerContrastColor,
                                        LocalThemedContainerBackgroundColor provides containerBackgroundColor,
                                        LocalThemedSurfaceBackdropColor provides effectiveHostBackdrop,
                                        LocalTonalContainerTier provides childTonalTier,
                                    ) {
                                        content()
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}
