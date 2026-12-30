package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import app.linkpoint.viewer.theme.subtleContainerTint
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
 * [SurfaceTreatment.GLOSS], hairline rule under [CardStyle.QUIET]/[CardStyle.RULE], or solid
 * border otherwise); non-danger headers return `null` so each layout pack inherits its default
 * card border policy and preserves Frutiger Aero's outer specular rim.
 */
fun resolveThemedAccordionHeaderBorderColor(
    isDanger: Boolean,
    colorScheme: ColorScheme,
): Color? = if (isDanger) colorScheme.error else null

/**
 * Resolves the container color passed to [ThemedSurface] for [ThemedAccordionSection].
 * Under [SurfaceTreatment.GLOSS], translucent danger tints are pre-composited onto
 * [ColorScheme.surfaceContainerHigh] so [ThemedSurface] activates the Frutiger Aero gloss shader
 * and routes the danger border into the specular rim; all other packs keep the exact
 * [resolveThemedAccordionHeaderContainerColor] fill.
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
    return if (isDanger && look.surfaceTreatment == SurfaceTreatment.GLOSS && headerBg.alpha < 1f) {
        ColorContrast.compositeOver(headerBg, colorScheme.surfaceContainerHigh)
    } else {
        headerBg
    }
}

/**
 * Resolves the horizontal padding for [ThemedAccordionSection] headers from the effective
 * surface color. Transparent [CardStyle.QUIET] (`LayoutPacks.PRESS`) headers align flush at
 * `0.dp`, while tinted danger headers and non-Press layouts retain [defaultHorizontalPadding].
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
    return resolveThemedCardHorizontalPadding(
        look = look,
        defaultHorizontal = defaultHorizontalPadding,
        containerColor = effectiveContainer,
    )
}

/**
 * Resolves WCAG-calibrated title, summary, leading icon/cap accent, and expand chevron colors
 * for [ThemedAccordionSection].
 *
 * Calibrates against both the opaque base header fill (composited over `surface` and
 * `surfaceContainerHigh` for translucent danger tints) and, under [SurfaceTreatment.GLOSS],
 * the peak Frutiger Aero gloss surface ([ColorContrast.aeroGlossCompositedSurface]), enforcing
 * `textFloor` (`4.5:1` standard, `7.0:1` high-contrast) for title and summary text and
 * `chromeFloor` (`3.0:1` standard, `4.5:1` high-contrast) for leading icons and chevrons.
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
    val backgrounds = if (look.surfaceTreatment == SurfaceTreatment.GLOSS && !highContrast) {
        baseSurfaces + baseSurfaces.map { base ->
            ColorContrast.aeroGlossCompositedSurface(base = base, highlight = specularHighlight)
        }
    } else {
        baseSurfaces
    }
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
 * Shared accessible collapsible accordion section used across `WorldActionSheet`,
 * `WorldToolsMenuSheet`, `PhototoolsDrawer`, and `QuickPrefsDrawer`.
 *
 * Built on [ThemedExpandableRow] so TalkBack announces localized expanded/collapsed states
 * via `linkpointExpandableSemantics` (WCAG 2.2 SC 4.1.2), keyboard/D-pad focus rings render
 * cleanly, and touch targets meet the `48.dp` minimum height requirement.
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
    activeBadgeTestTag: String? = null,
    countBadgeTestTag: String? = null,
    isDanger: Boolean = false,
    expandedStateLabel: String = viewerStringResource("a11y_state_expanded", "Expanded"),
    collapsedStateLabel: String = viewerStringResource("a11y_state_collapsed", "Collapsed"),
    headerAccessory: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val density = look.densityTokens
    val screenPadding = LocalLinkpointDensity.current.screenPadding
    val rowVerticalPadding = LocalLinkpointDensity.current.rowVerticalPadding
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
    val resolvedActiveBadgeText = activeBadgeText ?: if (activeCount > 0) {
        activeCount.toString()
    } else {
        viewerStringResource("world_accordion_active_badge", "Active")
    }

    Column(
        modifier = containerModifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = headerBg,
            shape = resolveThemedAccordionHeaderShape(
                look = look,
                fallbackShape = look.tileShape,
            ),
            borderColor = headerBorder,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedExpandableRow(
                expanded = expanded,
                onClick = onToggle,
                role = Role.Button,
                expandedStateLabel = expandedStateLabel,
                collapsedStateLabel = collapsedStateLabel,
                contentPadding = PaddingValues(horizontal = headerHorizontalPadding, vertical = rowVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier,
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (titlePresentation.text != title) {
                            Modifier.semantics { contentDescription = title }
                        } else {
                            Modifier
                        },
                    )
                    if (!summary.isNullOrBlank()) {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.labelSmall,
                            color = headerColors.summaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                headerAccessory?.invoke(this)
                if (showActiveBadge) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = activeBadgeColors.containerColor,
                        contentColor = activeBadgeColors.contentColor,
                        shape = look.badgeShape,
                        applySurfaceTreatment = false,
                        modifier = activeBadgeTestTag?.let { Modifier.testTag(it) } ?: Modifier,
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
                if (count != null && count > 0) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = countBadgeColors.containerColor,
                        contentColor = countBadgeColors.contentColor,
                        shape = look.badgeShape,
                        applySurfaceTreatment = false,
                        modifier = countBadgeTestTag?.let { Modifier.testTag(it) } ?: Modifier,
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
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = headerColors.chevronTint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                content = content,
            )
        }
    }
}
