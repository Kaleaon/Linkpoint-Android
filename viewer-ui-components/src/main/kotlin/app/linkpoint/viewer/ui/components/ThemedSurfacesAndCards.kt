package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.resolveThemedDashedBorderSpec

data class ResolvedSurfaceCornerGeometry(
    val effectiveCornerRadius: Dp,
    val effectiveBottomCornerRadius: Dp,
    val asymmetricCornerRadii: SurfaceCornerRadii?,
)

fun resolveThemedSurfaceCornerGeometry(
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

internal fun Modifier.themedViewportOverlayTacticalFrame(
    look: ResolvedLook,
    layout: LayoutPack,
    role: ThemedSurfaceRole,
    allowTacticalFrame: Boolean,
    showTacticalChevronNotches: Boolean,
    containerColor: Color,
    colorScheme: ColorScheme,
    cornerGeometry: ResolvedSurfaceCornerGeometry,
    highContrast: Boolean,
): Modifier {
    val effectiveHighContrast = highContrast || look.highContrast
    if (shouldUseStargateViewportOverlayTacticalFrame(
            look = look,
            role = role,
            allowTacticalFrame = allowTacticalFrame,
            containerColor = containerColor,
        )
    ) {
        return stargateTacticalFrameForSurface(
            accentColor = colorScheme.primary,
            containerColor = containerColor,
            colorScheme = colorScheme,
            chamferSize = layout.cornerSmall.coerceAtLeast(4.dp),
            strokeWidth = resolveStargateTacticalStrokeWidth(
                highContrast = effectiveHighContrast,
                baseWidth = 1.5.dp,
            ),
            showChevronNotches = showTacticalChevronNotches,
            cornerRadii = resolveStargateChromeCornerRadii(
                cornerRadii = cornerGeometry.asymmetricCornerRadii,
                cornerRadius = cornerGeometry.effectiveCornerRadius,
                bottomCornerRadius = cornerGeometry.effectiveBottomCornerRadius,
            ),
            highContrast = effectiveHighContrast,
        )
    }
    if (shouldUsePipBoyViewportOverlayBrackets(
            look = look,
            role = role,
            allowTacticalFrame = allowTacticalFrame,
            containerColor = containerColor,
        )
    ) {
        return pipBoyCornerBrackets(
            color = resolvePipBoyTacticalAccentColor(
                accentColor = colorScheme.primary,
                surfaceBackground = containerColor,
                highContrast = effectiveHighContrast,
            ),
            armLength = 8.dp,
            strokeWidth = if (effectiveHighContrast) 2.dp else 1.5.dp,
        )
    }
    return this
}

/**
 * Dedicated look-driven wrapper for floating 3D viewport overlays (pills, badges, drag handles,
 * and HUD banners rendered over `WorldSurfaceView`).
 *
 * Enforces [ThemedSurfaceRole.VIEWPORT_OVERLAY] so flat layout packs such as Metro always retain
 * contrast-clamped 1dp (or 2dp high-contrast) borders instead of inheriting borderless `CARD`
 * suppression, while Stargate Command renders chamfered tactical corner brackets by default and
 * [containerColor] defaults to [hudOverlaySurface].
 */
@Composable
fun ThemedViewportOverlay(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    allowBorderlessInBrutalist: Boolean = false,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    applySurfaceTreatment: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    allowSurfaceTreatment: Boolean = true,
    bevelRaised: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    enabled: Boolean = true,
    allowTacticalFrame: Boolean = true,
    showTacticalChevronNotches: Boolean = false,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    ThemedSurface(
        modifier = modifier,
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = shape,
        containerColor = containerColor ?: MaterialTheme.colorScheme.hudOverlaySurface(
            look = look,
            glassEnabled = glassEnabled,
        ),
        contentColor = contentColor,
        border = border,
        borderColor = borderColor,
        useDefaultBorder = useDefaultBorder,
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        applySurfaceTreatment = applySurfaceTreatment,
        contentPadding = contentPadding,
        allowSurfaceTreatment = allowSurfaceTreatment,
        bevelRaised = bevelRaised,
        allowRuleBorderRouting = allowRuleBorderRouting,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        enabled = enabled,
        allowTacticalFrame = allowTacticalFrame,
        showTacticalChevronNotches = showTacticalChevronNotches,
        content = content,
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
    allowBorderlessInBrutalist: Boolean = false,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    applySurfaceTreatment: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    allowSurfaceTreatment: Boolean = true,
    bevelRaised: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    enabled: Boolean = true,
    backdropColor: Color? = null,
    allowTacticalFrame: Boolean = true,
    showTacticalChevronNotches: Boolean = false,
    suppressTopRule: Boolean = false,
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
    val effectiveParentHostBackdrop = backdropColor
        ?.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
        ?: parentHostBackdrop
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
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = effectiveSurfaceTreatment,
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
        containerColor = containerColor,
        resolvedContainerColor = style.containerColor,
        parentTonalTier = parentTonalTier,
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
        hostBackdropColor = effectiveParentHostBackdrop,
        suppressTopRule = suppressTopRule,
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
    val nestedInAeroGlossHost = inAeroGlossHost &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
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
    val becomesAeroGlossHost = effectiveSurfaceTreatment &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !nestedInAeroGlossHost &&
        glassEnabled &&
        resolvedTreatmentContainer != Color.Transparent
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
            minTextContrast = look.textFloor,
            minChromeContrast = look.chromeFloor,
            linkpointColors = lp,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val glossedSurfaceSpec = if (
        effectiveSurfaceTreatment &&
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
        contentColor = frostedSurfaceSpec?.contentColor ?: glossedSurfaceSpec?.contentColor ?: effectiveContentColor,
        border = surfacePolicy.surfaceBorder,
        highContrast = highContrast,
        resolvedTreatmentContainer = resolvedTreatmentContainer,
        fallbackSurface = cs.surface,
    )
    val containerContrastColor = resolveThemedContainerContrastColor(
        containerColor = style.containerColor,
        colorScheme = cs,
    )

    val surfaceModifier = modifier.themedViewportOverlayTacticalFrame(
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

    Surface(
        modifier = surfaceModifier,
        shape = style.shape,
        color = resolvedSurfaceColors.containerColor,
        contentColor = resolvedSurfaceColors.contentColor,
        tonalElevation = surfacePolicy.tonalElevation,
        shadowElevation = surfacePolicy.shadowElevation,
        border = resolvedSurfaceColors.border,
    ) {
        val treatmentModifier = if (effectiveSurfaceTreatment && !nestedInFrostedHost && !nestedInAeroGlossHost) {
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
                glossRimBorderColor = surfacePolicy.glossRimBorderColor,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
                isSharpBevel = LookResolver.isSharpBevel(layout),
                bottomCornerRadius = effectiveBottomCornerRadius,
                drawRim = resolvedSurfaceColors.border == null,
                cornerRadii = asymmetricCornerRadii,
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
                .padding(contentPadding),
            propagateMinConstraints = true,
        ) {
            FrostedSurfaceContentTheme(frostedSpec = frostedSurfaceSpec, colorScheme = cs) {
                GlossedSurfaceContentTheme(glossedSpec = glossedSurfaceSpec, colorScheme = cs) {
                    val containerBackgroundColor = if (containerContrastColor != null) style.containerColor else null
                    val effectiveHostBackdrop = resolveEffectiveHostBackdropColor(
                        containerColor = resolvedTreatmentContainer,
                        parentBackdropColor = effectiveParentHostBackdrop,
                        fallbackSurface = cs.surface,
                    )
                    when {
                        becomesFrostedHost -> {
                            CompositionLocalProvider(
                                LocalFrostedBackdropHost provides true,
                                LocalContentColor provides resolvedSurfaceColors.contentColor,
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
    allowBorderlessInBrutalist: Boolean = false,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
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
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        playInteractionSound = playInteractionSound,
        applySurfaceTreatment = applySurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        allowTacticalFrame = allowTacticalFrame,
        showTacticalChevronNotches = showTacticalChevronNotches,
        frameModifier = frameModifier,
        selected = selected,
        content = content,
    )
}

/**
 * Toggleable overload of [ThemedSurface] delegating to [ThemedToggleableSurface] so toggle
 * controls automatically invert retro bevel polarity on press and checked states, suppress
 * conflicting flat borders under retro bevel chrome, and render one focus ring with >= 48.dp
 * touch targets.
 */
@Composable
fun ThemedSurface(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: ThemedSurfaceRole = ThemedSurfaceRole.TILE,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    allowBorderlessInBrutalist: Boolean = false,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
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
    ThemedToggleableSurface(
        checked = checked,
        onCheckedChange = onCheckedChange,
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
        allowBorderlessInBrutalist = allowBorderlessInBrutalist,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        playInteractionSound = playInteractionSound,
        applySurfaceTreatment = applySurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        allowTacticalFrame = allowTacticalFrame,
        showTacticalChevronNotches = showTacticalChevronNotches,
        semanticRole = semanticRole,
        onClickLabel = onClickLabel,
        content = content,
    )
}

/**
 * Applies [Modifier.frutigerAeroGloss] (backed by [ThemedFrutigerAeroGlossElement]) to a themed
 * interactive control, extracting symmetric or asymmetric corner radii from [shape] with
 * [defaultCornerRadius] fallback, clipping to [shape] when [clipToShape] is `true`, and
 * coordinating outer rim rendering via [drawRim].
 */
fun Modifier.themedAeroGlossControl(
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

fun resolveThemedBorderStroke(
    look: ResolvedLook,
    border: BorderStroke,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
    enforceMinWidth: Boolean = true,
    allowOnTonal: Boolean = false,
    normalizeNeutralOutline: Boolean = true,
): BorderStroke? {
    val suppressForRetroBevel = !allowOnRetroBevel && look.usesRetroBevelChrome() && border.brush is SolidColor
    val suppressForTonal = shouldSuppressTonalSurfaceBorder(
        look = look,
        useDefaultBorder = !allowOnTonal,
        border = border,
    )
    if (suppressForRetroBevel || suppressForTonal) {
        return null
    }
    val solidColor = (border.brush as? SolidColor)?.value
    val resolvedColor = if (enforceContrast && solidColor != null) {
        look.resolveInteractiveBorderColor(
            color = solidColor,
            containerColor = containerColor,
            normalizeNeutralOutline = normalizeNeutralOutline,
        )
    } else {
        solidColor
    }
    val isTransparentSolid = resolvedColor == Color.Transparent
    val resolvedWidth = if (enforceMinWidth && border.width > 0.dp && !isTransparentSolid) {
        border.width.coerceAtLeast(look.controlBorderWidth)
    } else {
        border.width
    }
    if (resolvedWidth <= 0.dp) {
        return null
    }
    val brush = if (resolvedColor != null && resolvedColor != solidColor) {
        SolidColor(resolvedColor)
    } else {
        border.brush
    }
    return if (resolvedWidth != border.width || brush !== border.brush) {
        BorderStroke(width = resolvedWidth, brush = brush)
    } else {
        border
    }
}

@Composable
fun Modifier.themedBorder(
    color: Color? = null,
    width: Dp? = null,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
    enforceMinWidth: Boolean = true,
    allowOnTonal: Boolean = false,
    normalizeNeutralOutline: Boolean = true,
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
        enforceMinWidth = enforceMinWidth,
        allowOnTonal = allowOnTonal,
        normalizeNeutralOutline = normalizeNeutralOutline,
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
 * Positive non-[Color.Transparent] widths are clamped to at least
 * [ResolvedLook.controlBorderWidth] when [enforceMinWidth] is `true`.
 * Active border colors are clamped to at least `3.0:1` against the look's default surfaces
 * and optional [containerColor] unless [enforceContrast] is `false` (for WCAG-exempt disabled
 * states).
 *
 * When [ResolvedLook.usesRetroBevelChrome] is true, flat solid strokes are suppressed
 * unless [allowOnRetroBevel] is `true` or [border] uses a non-solid brush.
 *
 * When [CardStyle.TONAL] is active in normal contrast (`!look.highContrast`), flat solid strokes
 * are suppressed unless [allowOnTonal] is `true` or [border] uses a non-solid brush.
 */
@Composable
fun Modifier.themedBorder(
    border: BorderStroke,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    enforceContrast: Boolean = true,
    allowOnRetroBevel: Boolean = false,
    containerColor: Color? = null,
    enforceMinWidth: Boolean = true,
    allowOnTonal: Boolean = false,
    normalizeNeutralOutline: Boolean = true,
): Modifier {
    val look = LocalLinkpointLook.current
    val resolvedBorder = resolveThemedBorderStroke(
        look = look,
        border = border,
        enforceContrast = enforceContrast,
        allowOnRetroBevel = allowOnRetroBevel,
        containerColor = containerColor,
        enforceMinWidth = enforceMinWidth,
        allowOnTonal = allowOnTonal,
        normalizeNeutralOutline = normalizeNeutralOutline,
    ) ?: return this
    val resolvedShape = shape ?: resolveThemedBorderShape(look, role)
    return this.border(border = resolvedBorder, shape = resolvedShape)
}

/**
 * Draws a look-driven dashed (or solid in wireframe chrome / High Contrast mode) outline using
 * [resolveThemedDashedBorderSpec] and semantic [role] shape unless [shape] is explicitly provided.
 *
 * Stroke width derives from [ResolvedLook.controlBorderWidth] (or [width] clamped to at least
 * [ResolvedLook.controlBorderWidth] when [enforceMinWidth] is `true`), border color defaults to
 * [ResolvedLook.wireframeInactiveBorderColor] routed through
 * [ResolvedLook.resolveInteractiveBorderColor] (clamping translucent wireframe borders to opaque
 * even when [enforceContrast] is `false`), and [Stroke] / [PathEffect] allocations are
 * remembered outside the draw lambda.
 *
 * Set [preserveDashAsNonColorCue] to `true` when dashing conveys a required non-color semantic
 * distinction (e.g., color-vision preview badges) that must remain dashed under wireframe chrome
 * ([ResolvedLook.usesWireframeChromePolicy]) and High Contrast modes.
 */
@Composable
fun Modifier.themedDashedBorder(
    color: Color? = null,
    width: Dp? = null,
    shape: Shape? = null,
    role: ThemedSurfaceRole = ThemedSurfaceRole.TILE,
    containerColor: Color? = null,
    dashLength: Dp = 4.dp,
    gapLength: Dp = 3.dp,
    enforceContrast: Boolean = true,
    enforceMinWidth: Boolean = true,
    preserveDashAsNonColorCue: Boolean = false,
): Modifier {
    val look = LocalLinkpointLook.current
    val colorScheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val spec = resolveThemedDashedBorderSpec(
        look = look,
        colorScheme = colorScheme,
        color = color,
        width = width,
        containerColor = containerColor,
        dashLength = dashLength,
        gapLength = gapLength,
        enforceContrast = enforceContrast,
        enforceMinWidth = enforceMinWidth,
        preserveDashAsNonColorCue = preserveDashAsNonColorCue,
    )
    if (spec.strokeWidth <= 0.dp || spec.color == Color.Transparent) {
        return this
    }
    val resolvedShape = shape ?: resolveThemedBorderShape(look, role)
    val stroke = remember(density, spec.strokeWidth, spec.dashed, spec.dashLength, spec.gapLength) {
        with(density) {
            val strokeWidthPx = spec.strokeWidth.toPx()
            val pathEffect = if (spec.dashed) {
                PathEffect.dashPathEffect(
                    floatArrayOf(spec.dashLength.toPx(), spec.gapLength.toPx()),
                    0f,
                )
            } else {
                null
            }
            Stroke(width = strokeWidthPx, pathEffect = pathEffect)
        }
    }
    return this.drawWithContent {
        drawContent()
        val strokeWidthPx = stroke.width
        if (size.width > strokeWidthPx && size.height > strokeWidthPx) {
            val halfStroke = strokeWidthPx / 2f
            inset(halfStroke) {
                val outline = resolvedShape.createOutline(size, layoutDirection, this)
                drawOutline(
                    outline = outline,
                    color = spec.color,
                    style = stroke,
                )
            }
        }
    }
}
