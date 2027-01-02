package app.linkpoint.viewer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
/**
 * Resolves the header surface shape for [ThemedAccordionSection] from [look].
 * Returns `null` under [CardStyle.QUIET] (`LayoutPacks.PRESS`) and [CardStyle.RULE]
 * (`LayoutPacks.RULE_RAIL`) so [ThemedSurface] uses the look-derived card shape (`RectangleShape`)
 * instead of a hardcoded rounded shape, while preserving [fallbackShape] for all other packs.
 */
fun resolveThemedAccordionHeaderShape(
    look: ResolvedLook,
    fallbackShape: Shape,
): Shape? = if (look.look.card == CardStyle.QUIET || look.look.card == CardStyle.RULE) {
    null
} else {
    fallbackShape
}

/**
 * Resolves the header fill for [ThemedAccordionSection].
 * Danger sections preserve the subtle error container tint; non-danger borderless [CardStyle.TONAL]
 * headers step up to [ColorScheme.surfaceContainerHighest] so they separate cleanly from
 * `surfaceContainerHigh` tonal panels and bottom sheets, while non-tonal packs keep
 * [ColorScheme.surfaceContainerHigh].
 */
fun resolveThemedAccordionHeaderContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isDanger: Boolean,
    highContrast: Boolean = look.highContrast,
): Color = when {
    isDanger -> colorScheme.subtleContainerTint(
        tone = ContainerTone.ERROR,
        highContrast = highContrast,
        brutalist = look.usesWireframeChromePolicy,
    )

    look.look.card == CardStyle.TONAL -> colorScheme.surfaceContainerHighest

    else -> colorScheme.surfaceContainerHigh
}

@Immutable
data class ThemedAccordionBadgeColors(
    val containerColor: Color,
    val contentColor: Color,
)

@Immutable
data class ThemedAccordionHeaderColors(
    val titleColor: Color,
    val summaryColor: Color,
    val accentTint: Color,
    val chevronTint: Color,
)

/**
 * Resolves the explicit border color passed to [ThemedSurface] for [ThemedAccordionSection].
 * Danger headers pass [ColorScheme.error] (routed into the Frutiger Aero specular rim under
 * [SurfaceTreatment.GLOSS], the Liquid Glass frosted rim under [SurfaceTreatment.FROSTED],
 * hairline rule under [CardStyle.QUIET]/[CardStyle.RULE], or solid border otherwise);
 * non-danger headers return `null` so each layout pack inherits its default card border policy
 * and preserves shader rim rendering.
 */
fun resolveThemedAccordionHeaderBorderColor(
    isDanger: Boolean,
    colorScheme: ColorScheme,
): Color? = if (isDanger) colorScheme.error else null

/**
 * Resolves the container color passed to [ThemedSurface] for [ThemedAccordionSection].
 * Under [SurfaceTreatment.GLOSS] and [SurfaceTreatment.FROSTED] in standard contrast, translucent
 * danger tints are pre-composited onto [ColorScheme.surfaceContainerHigh] so [ThemedSurface]
 * activates the gloss/frosted shader backdrop and routes the danger border into the specular or
 * frosted rim; all other packs keep the exact [resolveThemedAccordionHeaderContainerColor] fill.
 */
fun resolveThemedAccordionHeaderSurfaceContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isDanger: Boolean,
    highContrast: Boolean = look.highContrast,
): Color {
    val headerBg = resolveThemedAccordionHeaderContainerColor(
        look = look,
        colorScheme = colorScheme,
        isDanger = isDanger,
        highContrast = highContrast,
    )
    val preCompositeDanger = when (look.surfaceTreatment) {
        SurfaceTreatment.GLOSS,
        SurfaceTreatment.FROSTED,
        SurfaceTreatment.AQUA_PORCELAIN,
        -> true

        SurfaceTreatment.STANDARD,
        SurfaceTreatment.BEVEL,
        -> false
    }
    return if (isDanger && !highContrast && preCompositeDanger && headerBg.alpha < 1f) {
        ColorContrast.compositeOver(headerBg, colorScheme.surfaceContainerHigh)
    } else {
        headerBg
    }
}

/**
 * Resolves the horizontal padding for [ThemedAccordionSection] headers from the effective
 * surface color. Transparent [CardStyle.RULE] (`LayoutPacks.SWISS`, `LayoutPacks.RULE_RAIL`)
 * headers align at `2.dp` to match sibling ruled cards, transparent [CardStyle.QUIET]
 * (`LayoutPacks.PRESS`) headers align flush at `0.dp`, and tinted danger or boxed headers retain
 * [defaultHorizontalPadding].
 */
fun resolveThemedAccordionHeaderHorizontalPadding(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isDanger: Boolean,
    highContrast: Boolean = look.highContrast,
    defaultHorizontalPadding: Dp = look.densityTokens.screenPadding,
): Dp {
    val effectiveContainer = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = colorScheme,
        role = ThemedSurfaceRole.CARD,
        containerColor = resolveThemedAccordionHeaderSurfaceContainerColor(
            look = look,
            colorScheme = colorScheme,
            isDanger = isDanger,
            highContrast = highContrast,
        ),
    )
    return resolveThemedCardRuleAwareHorizontalPadding(
        look = look,
        defaultHorizontal = defaultHorizontalPadding,
        containerColor = effectiveContainer,
    )
}

/**
 * Resolves the start indentation for expanded [ThemedAccordionSection] bodies.
 * Transparent ruled and quiet layouts ([CardStyle.RULE], [CardStyle.QUIET]) stay flush (`0.dp`)
 * with the modular grid; boxed packs preserve `look.densityTokens.compactSpacing`.
 */
fun resolveThemedAccordionBodyStartPadding(
    look: ResolvedLook,
): Dp = when (look.look.card) {
    CardStyle.RULE, CardStyle.QUIET -> 0.dp
    else -> look.densityTokens.compactSpacing
}

/**
 * Returns `true` when [ThemedAccordionSection] bodies should render flat without a nested
 * [ThemedSurfaceRole.CARD] wrapper so [CardStyle.RULE] and [CardStyle.QUIET] packs do not stack
 * a second hairline rule below the accordion header.
 */
fun usesFlatThemedAccordionBody(
    look: ResolvedLook,
): Boolean = look.look.card == CardStyle.RULE || look.look.card == CardStyle.QUIET

/**
 * Resolves the inner content padding for [ThemedAccordionBodyContainer].
 * Under [CardStyle.RULE] (`SWISS`, `RULE_RAIL`), horizontal padding uses `2.dp` to align with
 * sibling ruled cards and headers; under [CardStyle.QUIET] (`PRESS`), horizontal padding is `0.dp`
 * flush; boxed packs preserve [boxedContentPadding].
 */
fun resolveThemedAccordionBodyContentPadding(
    look: ResolvedLook,
    boxedContentPadding: PaddingValues,
): PaddingValues = when (look.look.card) {
    CardStyle.RULE -> PaddingValues(
        start = 2.dp,
        top = look.densityTokens.compactSpacing,
        end = 2.dp,
        bottom = look.densityTokens.compactSpacing,
    )

    CardStyle.QUIET -> PaddingValues(
        start = 0.dp,
        top = look.densityTokens.compactSpacing,
        end = 0.dp,
        bottom = look.densityTokens.compactSpacing,
    )

    else -> boxedContentPadding
}

/**
 * Rule-aware body container for expanded [ThemedAccordionSection] content.
 * On [CardStyle.RULE] and [CardStyle.QUIET] packs, renders a flat unruled container aligned to the
 * modular grid (`2.dp` horizontal inset on `RULE`, `0.dp` on `QUIET`) instead of nesting a second
 * [ThemedSurfaceRole.CARD] hairline rule. On boxed packs, preserves [ThemedSurface] card framing
 * and [boxedContentPadding].
 */
@Composable
fun ThemedAccordionBodyContainer(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color? = null,
    boxedContentPadding: PaddingValues = PaddingValues(LocalLinkpointDensity.current.cardPadding),
    shape: Shape? = null,
    borderColor: Color? = null,
    enabled: Boolean = true,
    bevelRaised: Boolean = true,
    content: @Composable (contentPadding: PaddingValues) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val resolvedPadding = resolveThemedAccordionBodyContentPadding(
        look = look,
        boxedContentPadding = boxedContentPadding,
    )
    if (usesFlatThemedAccordionBody(look)) {
        Box(
            modifier = modifier.fillMaxWidth(),
            propagateMinConstraints = true,
        ) {
            content(resolvedPadding)
        }
    } else {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = containerColor,
            contentColor = contentColor,
            shape = shape,
            borderColor = borderColor,
            enabled = enabled,
            bevelRaised = bevelRaised,
            modifier = modifier.fillMaxWidth(),
        ) {
            content(resolvedPadding)
        }
    }
}

/**
 * Resolves WCAG-calibrated title, summary, leading icon/cap accent, and expand chevron colors
 * for [ThemedAccordionSection].
 *
 * Calibrates against the opaque base header fill (composited over `surface` and
 * `surfaceContainerHigh` for translucent danger tints), the peak Frutiger Aero gloss surface
 * ([ColorContrast.aeroGlossCompositedSurface]) under [SurfaceTreatment.GLOSS], and the Liquid
 * Glass frosted composite envelope ([ResolvedLook.frostedCardEnvelope],
 * [resolveFrostedSurfaceTreatment], and [ColorContrast.frostedControlCompositeEnvelope]) under
 * [SurfaceTreatment.FROSTED], enforcing `textFloor` (`4.5:1` standard, `7.0:1` high-contrast)
 * for title and summary text and `chromeFloor` (`3.0:1` standard, `4.5:1` high-contrast) for
 * leading icons and chevrons.
 */
fun resolveThemedAccordionHeaderColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isDanger: Boolean,
    highContrast: Boolean = look.highContrast,
    specularHighlight: Color = ColorContrast.specularHighlightFor(colorScheme),
): ThemedAccordionHeaderColors {
    val headerBg = resolveThemedAccordionHeaderContainerColor(
        look = look,
        colorScheme = colorScheme,
        isDanger = isDanger,
        highContrast = highContrast,
    )
    val textFloor = if (highContrast == look.highContrast) {
        look.textFloor
    } else {
        ColorContrast.textFloor(highContrast)
    }
    val chromeFloor = if (highContrast == look.highContrast) {
        look.chromeFloor
    } else {
        ColorContrast.chromeFloor(highContrast)
    }
    val baseSurfaces = buildList {
        if (headerBg.alpha < 1f) {
            add(ColorContrast.compositeOver(headerBg, colorScheme.surfaceContainerHigh))
            add(ColorContrast.compositeOver(headerBg, colorScheme.surface))
        } else {
            val opaqueBase = headerBg.copy(alpha = 1f)
            add(opaqueBase)
            if (look.cardSurface == Color.Transparent) {
                val contrastBg = look.cardContrastSurface.copy(alpha = 1f)
                if (contrastBg != opaqueBase) {
                    add(contrastBg)
                }
            }
        }
    }
    val frostedBackdrops = if (look.surfaceTreatment == SurfaceTreatment.FROSTED && !highContrast) {
        val frostedBase = resolveThemedAccordionHeaderSurfaceContainerColor(
            look = look,
            colorScheme = colorScheme,
            isDanger = isDanger,
            highContrast = false,
        ).copy(alpha = 1f)
        val frostedIsLight = ColorContrast.isLightSurface(frostedBase)
        val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
        val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
        val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
        buildList {
            if (!isDanger && look.frostedCardEnvelope.isNotEmpty()) {
                addAll(look.frostedCardEnvelope)
            }
            addAll(
                resolveFrostedSurfaceTreatment(
                    resolvedContainer = frostedBase,
                    isLight = frostedIsLight,
                    colorScheme = colorScheme,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                    minTextContrast = textFloor,
                    minChromeContrast = chromeFloor,
                ).compositeEnvelope,
            )
            addAll(
                ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = frostedBase,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = specularHighlight,
                    isLight = frostedIsLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                    minTextContrast = textFloor,
                ),
            )
        }
    } else {
        emptyList()
    }
    val backgrounds = baseSurfaces.flatMap { base ->
        look.contrastBackdropsFor(
            baseSurface = base,
            colorScheme = colorScheme,
            highContrast = highContrast,
            specularHighlight = specularHighlight,
            frostedBackdrops = frostedBackdrops,
        )
    }.distinct()
    val roleColor = resolveSectionTitleColor(
        role = look.sectionTitleChrome.titleColorRole,
        colorScheme = colorScheme,
    )
    return ThemedAccordionHeaderColors(
        titleColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = if (isDanger) colorScheme.error else roleColor,
            backgrounds = backgrounds,
            minRatio = textFloor,
        ),
        summaryColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = backgrounds,
            minRatio = textFloor,
        ),
        accentTint = ColorContrast.ensureMinContrastAgainstAll(
            fg = if (isDanger) colorScheme.error else roleColor,
            backgrounds = backgrounds,
            minRatio = chromeFloor,
        ),
        chevronTint = ColorContrast.ensureMinContrastAgainstAll(
            fg = if (isDanger) colorScheme.error else colorScheme.onSurfaceVariant,
            backgrounds = backgrounds,
            minRatio = chromeFloor,
        ),
    )
}

/**
 * Resolves the count badge container and WCAG-calibrated text colors for [ThemedAccordionSection].
 * Under [CardStyle.TONAL], non-danger badges use [ColorScheme.secondaryContainer] /
 * [ColorScheme.onSecondaryContainer] so they remain visually distinct against the
 * `surfaceContainerHighest` header fill across every palette; non-tonal packs keep
 * [ColorScheme.surfaceContainerHighest] and danger badges preserve `errorContainer`.
 * Foreground ink is calibrated against the opaque badge container fill using [ResolvedLook.textFloor].
 */
fun resolveThemedAccordionCountBadgeColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isDanger: Boolean,
): ThemedAccordionBadgeColors {
    val (containerColor, rawContentColor) = when {
        isDanger -> colorScheme.errorContainer to colorScheme.onErrorContainer
        look.look.card == CardStyle.TONAL -> colorScheme.secondaryContainer to colorScheme.onSecondaryContainer
        else -> colorScheme.surfaceContainerHighest to colorScheme.onSurfaceVariant
    }
    return ThemedAccordionBadgeColors(
        containerColor = containerColor,
        contentColor = ColorContrast.ensureMinContrast(
            fg = rawContentColor,
            bg = containerColor.copy(alpha = 1f),
            minRatio = look.textFloor,
        ),
    )
}

/**
 * Resolves the active-override badge container and WCAG-calibrated text colors for
 * [ThemedAccordionSection]. Danger sections preserve [ColorScheme.errorContainer] /
 * [ColorScheme.onErrorContainer]; normal sections use [ColorScheme.primaryContainer] /
 * [ColorScheme.onPrimaryContainer]. Foreground ink is calibrated against the opaque
 * badge container fill using [ResolvedLook.textFloor].
 */
fun resolveThemedAccordionActiveBadgeColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isDanger: Boolean,
): ThemedAccordionBadgeColors {
    val (containerColor, rawContentColor) = if (isDanger) {
        colorScheme.errorContainer to colorScheme.onErrorContainer
    } else {
        colorScheme.primaryContainer to colorScheme.onPrimaryContainer
    }
    return ThemedAccordionBadgeColors(
        containerColor = containerColor,
        contentColor = ColorContrast.ensureMinContrast(
            fg = rawContentColor,
            bg = containerColor.copy(alpha = 1f),
            minRatio = look.textFloor,
        ),
    )
}

/**
 * Tokenized collapsible section header shared by [ThemedAccordionSection] and standalone
 * `LazyVerticalGrid` header items (such as Appearance Diagnostics in `OutfitsWornSubView`) that
 * cannot nest their expanded grid items inside a single [Column].
 *
 * Built on [ThemedExpandableRow] so TalkBack exposes programmatic heading semantics via
 * [Modifier.linkpointHeading] (WCAG 2.2 SC 1.3.1), announces localized expanded/collapsed states
 * via `linkpointExpandableSemantics` and descriptive badge labels (WCAG 2.2 SC 4.1.2), wraps
 * titles/summaries and reflows metadata badges cleanly up to 200% font scaling and `320.dp`
 * viewports (WCAG 2.2 SC 1.4.4, SC 1.4.10), renders keyboard/D-pad focus rings cleanly, and meets
 * the `48.dp` minimum touch-target height requirement.
 */
@Composable
fun ThemedAccordionHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    surfaceModifier: Modifier = Modifier,
    icon: ImageVector? = null,
    summary: String? = null,
    count: Int? = null,
    activeCount: Int = 0,
    hasActiveOverride: Boolean = false,
    activeBadgeText: String? = null,
    activeBadgeContentDescription: String? = null,
    countBadgeContentDescription: String? = null,
    activeBadgeTestTag: String? = null,
    countBadgeTestTag: String? = null,
    isHeading: Boolean = true,
    isDanger: Boolean = false,
    enabled: Boolean = true,
    toggleEnabled: Boolean = true,
    invertBevelWhenExpanded: Boolean = true,
    onClickLabel: String? = null,
    headerContentDescription: String? = null,
    expandedStateLabel: String = viewerStringResource("a11y_state_expanded", "Expanded"),
    collapsedStateLabel: String = viewerStringResource("a11y_state_collapsed", "Collapsed"),
    sound: UiInteractionSound? = if (!expanded) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF,
    headerAccessory: (@Composable RowScope.() -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val composeDensity = LocalDensity.current
    val effectiveMotion = rememberEffectiveLinkpointMotion()
    val animatedChevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = effectiveMotion.toggleSlideSpec(),
        label = "themed_accordion_chevron",
    )
    val chevronRotation = if (effectiveMotion.isMotionCollapsed) {
        if (expanded) 180f else 0f
    } else {
        animatedChevronRotation
    }
    val density = look.densityTokens
    val screenPadding = LocalLinkpointDensity.current.screenPadding
    val rowVerticalPadding = LocalLinkpointDensity.current.rowVerticalPadding
    val headerInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val headerBevelRaised = rememberBevelRaised(
        look = look,
        interactionSource = headerInteractionSource,
        selectedOrActive = invertBevelWhenExpanded && expanded,
        enabled = enabled,
    )
    val headerBg = resolveThemedAccordionHeaderSurfaceContainerColor(
        look = look,
        colorScheme = cs,
        isDanger = isDanger,
        highContrast = highContrast,
    )
    val activeBadgeColors = resolveThemedAccordionActiveBadgeColors(
        look = look,
        colorScheme = cs,
        isDanger = isDanger,
    )
    val countBadgeColors = resolveThemedAccordionCountBadgeColors(
        look = look,
        colorScheme = cs,
        isDanger = isDanger,
    )
    val headerColors = resolveThemedAccordionHeaderColors(
        look = look,
        colorScheme = cs,
        isDanger = isDanger,
        highContrast = highContrast,
        specularHighlight = lp.specularHighlight,
    )
    val headerHorizontalPadding = resolveThemedAccordionHeaderHorizontalPadding(
        look = look,
        colorScheme = cs,
        isDanger = isDanger,
        highContrast = highContrast,
        defaultHorizontalPadding = screenPadding,
    )
    val headerBorder = resolveThemedAccordionHeaderBorderColor(
        isDanger = isDanger,
        colorScheme = cs,
    )
    val accentTint = headerColors.accentTint
    val titleColor = headerColors.titleColor
    val sectionChrome = look.sectionTitleChrome
    val titlePresentation = resolveSectionTitlePresentation(
        title = title,
        sectionChrome = sectionChrome,
        headerLetterSpacing = look.headerLetterSpacing,
        uppercaseHeaders = look.uppercaseLabels,
        defaultStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        metroStyle = MaterialTheme.typography.titleMedium,
    )
    val leadingIndicatorTestTag = if (sectionChrome.leadingIndicator == SectionTitleLeadingIndicator.LCARS_PILL_CAP) {
        "themed_accordion_lcars_pill_cap"
    } else {
        null
    }
    val showActiveBadge = hasActiveOverride || activeCount > 0
    val showCountBadge = count != null && count > 0
    val resolvedActiveBadgeText = activeBadgeText ?: if (activeCount > 0) {
        activeCount.toString()
    } else {
        stringResource(UiComponentsR.string.world_accordion_active_badge)
    }
    val resolvedActiveDescription = if (showActiveBadge) {
        activeBadgeContentDescription ?: activeBadgeText ?: if (activeCount > 0) {
            stringResource(UiComponentsR.string.world_accordion_active_count_cd, activeCount)
        } else {
            resolvedActiveBadgeText
        }
    } else {
        null
    }
    val resolvedCountDescription = if (showCountBadge) {
        countBadgeContentDescription ?: pluralStringResource(
            UiComponentsR.plurals.world_accordion_item_count_cd,
            count,
            count,
        )
    } else {
        null
    }
    val hasTrailingMetadata = headerAccessory != null || showActiveBadge || showCountBadge
    var measuredHeaderWidthDp by remember { mutableStateOf<Dp?>(null) }
    val shouldStackMetadata = hasTrailingMetadata && (
        currentEffectiveFontScale() >= 1.3f ||
            (
                measuredHeaderWidthDp != null && (
                    measuredHeaderWidthDp!! < 280.dp ||
                        (
                            measuredHeaderWidthDp!! < 340.dp &&
                                (
                                    (headerAccessory != null && (showActiveBadge || showCountBadge)) ||
                                        (showActiveBadge && showCountBadge)
                                    )
                            )
                    )
                )
        )
    val headerModifier = if (isHeading) {
        modifier.linkpointHeading()
    } else {
        modifier
    }

    val activeBadge: @Composable () -> Unit = {
        if (showActiveBadge) {
            val badgeModifier = (activeBadgeTestTag?.let { Modifier.testTag(it) } ?: Modifier).let { base ->
                if (!resolvedActiveDescription.isNullOrBlank()) {
                    base.semantics { contentDescription = resolvedActiveDescription }
                } else {
                    base
                }
            }
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = activeBadgeColors.containerColor,
                contentColor = activeBadgeColors.contentColor,
                shape = look.badgeShape,
                applySurfaceTreatment = false,
                modifier = badgeModifier,
            ) {
                Text(
                    text = resolvedActiveBadgeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(
                        horizontal = density.compactSpacing,
                        vertical = density.microSpacing,
                    ),
                )
            }
        }
    }
    val countBadge: @Composable () -> Unit = {
        if (showCountBadge) {
            val badgeModifier = (countBadgeTestTag?.let { Modifier.testTag(it) } ?: Modifier).let { base ->
                if (!resolvedCountDescription.isNullOrBlank()) {
                    base.semantics { contentDescription = resolvedCountDescription }
                } else {
                    base
                }
            }
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = countBadgeColors.containerColor,
                contentColor = countBadgeColors.contentColor,
                shape = look.badgeShape,
                applySurfaceTreatment = false,
                modifier = badgeModifier,
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(
                        horizontal = density.compactSpacing,
                        vertical = density.microSpacing,
                    ),
                )
            }
        }
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = headerBg,
        shape = resolveThemedAccordionHeaderShape(
            look = look,
            fallbackShape = look.tileShape,
        ),
        borderColor = headerBorder,
        enabled = enabled,
        bevelRaised = headerBevelRaised,
        modifier = surfaceModifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                measuredHeaderWidthDp = with(composeDensity) { size.width.toDp() }
            },
    ) {
        ThemedExpandableRow(
            expanded = expanded,
            onClick = onToggle,
            enabled = toggleEnabled,
            role = Role.Button,
            onClickLabel = onClickLabel,
            contentDescription = headerContentDescription,
            expandedStateLabel = expandedStateLabel,
            collapsedStateLabel = collapsedStateLabel,
            contentPadding = PaddingValues(horizontal = headerHorizontalPadding, vertical = rowVerticalPadding),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
            interactionSource = headerInteractionSource,
            sound = sound,
            modifier = headerModifier,
        ) {
            SectionTitleLeadingIndicatorChrome(
                indicator = sectionChrome.leadingIndicator,
                color = accentTint,
                look = look,
                testTag = leadingIndicatorTestTag,
            )
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Text(
                    text = titlePresentation.text,
                    style = titlePresentation.textStyle,
                    color = titleColor,
                    softWrap = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { base ->
                            if (isHeading) {
                                base.linkpointHeading()
                            } else {
                                base
                            }
                        }
                        .let { base ->
                            if (titlePresentation.text != title) {
                                base.semantics { contentDescription = title }
                            } else {
                                base
                            }
                        },
                )
                if (!summary.isNullOrBlank()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = headerColors.summaryColor,
                        softWrap = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (shouldStackMetadata) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        headerAccessory?.invoke(this)
                        activeBadge()
                        countBadge()
                    }
                }
            }
            if (!shouldStackMetadata) {
                headerAccessory?.invoke(this)
                activeBadge()
                countBadge()
            }
            Icon(
                imageVector = LinkpointIcons.Nav.ExpandMore,
                contentDescription = null,
                tint = headerColors.chevronTint,
                modifier = Modifier
                    .size(20.dp)
                    .testTag("themed_accordion_chevron")
                    .rotate(chevronRotation),
            )
        }
    }
}

/**
 * Collapsible section header + indented body container used across world tools, settings, and
 * inspector sheets.
 *
 * Built on [ThemedAccordionHeader] and [ThemedExpandableRow] so TalkBack exposes programmatic
 * heading semantics via [Modifier.linkpointHeading] (WCAG 2.2 SC 1.3.1), announces localized
 * expanded/collapsed states via `linkpointExpandableSemantics` and descriptive badge labels
 * (WCAG 2.2 SC 4.1.2), wraps titles/summaries and reflows metadata badges cleanly up to 200% font
 * scaling and `320.dp` viewports (WCAG 2.2 SC 1.4.4, SC 1.4.10), renders keyboard/D-pad focus
 * rings cleanly, and meets the `48.dp` minimum touch-target height requirement.
 */
@Composable
fun ThemedAccordionSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    containerModifier: Modifier = Modifier,
    icon: ImageVector? = null,
    summary: String? = null,
    count: Int? = null,
    activeCount: Int = 0,
    hasActiveOverride: Boolean = false,
    activeBadgeText: String? = null,
    activeBadgeContentDescription: String? = null,
    countBadgeContentDescription: String? = null,
    activeBadgeTestTag: String? = null,
    countBadgeTestTag: String? = null,
    isHeading: Boolean = true,
    isDanger: Boolean = false,
    enabled: Boolean = true,
    toggleEnabled: Boolean = true,
    invertBevelWhenExpanded: Boolean = true,
    onClickLabel: String? = null,
    headerContentDescription: String? = null,
    expandedStateLabel: String = viewerStringResource("a11y_state_expanded", "Expanded"),
    collapsedStateLabel: String = viewerStringResource("a11y_state_collapsed", "Collapsed"),
    sound: UiInteractionSound? = if (!expanded) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF,
    headerAccessory: (@Composable RowScope.() -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
    headerSurfaceModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val effectiveMotion = rememberEffectiveLinkpointMotion()
    Column(
        modifier = containerModifier.fillMaxWidth(),
    ) {
        ThemedAccordionHeader(
            title = title,
            expanded = expanded,
            onToggle = onToggle,
            modifier = modifier,
            surfaceModifier = headerSurfaceModifier,
            icon = icon,
            summary = summary,
            count = count,
            activeCount = activeCount,
            hasActiveOverride = hasActiveOverride,
            activeBadgeText = activeBadgeText,
            activeBadgeContentDescription = activeBadgeContentDescription,
            countBadgeContentDescription = countBadgeContentDescription,
            activeBadgeTestTag = activeBadgeTestTag,
            countBadgeTestTag = countBadgeTestTag,
            isHeading = isHeading,
            isDanger = isDanger,
            enabled = enabled,
            toggleEnabled = toggleEnabled,
            invertBevelWhenExpanded = invertBevelWhenExpanded,
            onClickLabel = onClickLabel,
            headerContentDescription = headerContentDescription,
            expandedStateLabel = expandedStateLabel,
            collapsedStateLabel = collapsedStateLabel,
            sound = sound,
            headerAccessory = headerAccessory,
            interactionSource = interactionSource,
        )
        AnimatedVisibility(
            visible = expanded,
            enter = effectiveMotion.expandEnterTransition(),
            exit = effectiveMotion.shrinkExitTransition(),
            label = "themed_accordion_body",
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        top = look.cardStackSpacing,
                        start = resolveThemedAccordionBodyStartPadding(look),
                    ),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                content = content,
            )
        }
    }
}
