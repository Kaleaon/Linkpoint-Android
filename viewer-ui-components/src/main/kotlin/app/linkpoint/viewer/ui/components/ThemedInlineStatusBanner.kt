package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Immutable
data class ThemedInlineStatusBannerColors(
    val containerColor: Color,
    val borderColor: Color,
    val contentColor: Color,
)

object ThemedInlineStatusBannerDefaults {
    val ICON_SIZE: Dp = 18.dp
    const val TONAL_SEMANTIC_BANNER_BLEND_FRACTION: Float = 0.16f
}

fun resolveThemedInlineStatusBannerLiveRegionMode(
    tone: StatusBadgeTone,
): LiveRegionMode = if (tone == StatusBadgeTone.ERROR) {
    LiveRegionMode.Assertive
} else {
    LiveRegionMode.Polite
}

private fun resolveTonalInlineStatusBannerBaseSurface(
    cs: ColorScheme,
): Color = if (cs.surfaceContainerHigh.copy(alpha = 1f) != cs.surfaceContainerLow.copy(alpha = 1f)) {
    cs.surfaceContainerHigh.copy(alpha = 1f)
} else {
    cs.surfaceContainerHighest.copy(alpha = 1f)
}

private fun resolveTonalInlineStatusBannerSemanticFill(
    baseSurface: Color,
    accent: Color,
    rawText: Color,
    highContrast: Boolean,
): Color = AccessibleControlsDefaults.resolveTintedSurfaceColors(
    parentSurface = baseSurface,
    tintSource = accent,
    blendFraction = ThemedInlineStatusBannerDefaults.TONAL_SEMANTIC_BANNER_BLEND_FRACTION,
    rawText = rawText,
    rawIcon = accent,
    rawBorder = accent,
    highContrast = highContrast,
).effectiveBackground.copy(alpha = 1f)

fun resolveThemedInlineStatusBannerColors(
    tone: StatusBadgeTone,
    cs: ColorScheme,
    lp: LinkpointColors,
    highContrast: Boolean = false,
    cardStyle: CardStyle? = null,
    usesWireframeChromePolicy: Boolean = false,
    neutralBorderColor: Color = cs.outlineVariant,
): ThemedInlineStatusBannerColors {
    val isTonal = cardStyle == CardStyle.TONAL
    val tonalBase = if (isTonal) {
        resolveTonalInlineStatusBannerBaseSurface(cs = cs)
    } else {
        cs.surfaceContainerLow
    }
    return when (tone) {
        StatusBadgeTone.ERROR -> ThemedInlineStatusBannerColors(
            containerColor = cs.subtleContainerTint(
                tone = ContainerTone.ERROR,
                highContrast = highContrast,
                brutalist = usesWireframeChromePolicy,
            ),
            borderColor = cs.error,
            contentColor = cs.error,
        )

        StatusBadgeTone.WARNING -> ThemedInlineStatusBannerColors(
            containerColor = if (isTonal) {
                resolveTonalInlineStatusBannerSemanticFill(
                    baseSurface = tonalBase,
                    accent = lp.warn,
                    rawText = cs.onSurface,
                    highContrast = highContrast,
                )
            } else {
                cs.surfaceContainerLow
            },
            borderColor = lp.warn,
            contentColor = cs.onSurface,
        )

        StatusBadgeTone.POSITIVE -> ThemedInlineStatusBannerColors(
            containerColor = if (isTonal) {
                resolveTonalInlineStatusBannerSemanticFill(
                    baseSurface = tonalBase,
                    accent = lp.ok,
                    rawText = cs.onSurface,
                    highContrast = highContrast,
                )
            } else {
                cs.surfaceContainerLow
            },
            borderColor = lp.ok,
            contentColor = cs.onSurface,
        )

        StatusBadgeTone.PRIMARY -> ThemedInlineStatusBannerColors(
            containerColor = cs.subtleContainerTint(
                tone = ContainerTone.PRIMARY,
                highContrast = highContrast,
                brutalist = usesWireframeChromePolicy,
            ),
            borderColor = cs.primary,
            contentColor = cs.primary,
        )

        StatusBadgeTone.NEUTRAL -> ThemedInlineStatusBannerColors(
            containerColor = if (isTonal) tonalBase else cs.surfaceContainerLow,
            borderColor = neutralBorderColor,
            contentColor = cs.onSurfaceVariant,
        )
    }
}

fun resolveThemedInlineStatusBannerColors(
    tone: StatusBadgeTone,
    look: ResolvedLook,
    cs: ColorScheme,
    lp: LinkpointColors,
): ThemedInlineStatusBannerColors = resolveThemedInlineStatusBannerColors(
    tone = tone,
    cs = cs,
    lp = lp,
    highContrast = look.highContrast,
    cardStyle = look.look.card,
    usesWireframeChromePolicy = look.usesWireframeChromePolicy,
    neutralBorderColor = look.wireframeInactiveBorderColor(cs),
)

@Immutable
data class ThemedInlineStatusBannerSurfaceStyle(
    val role: ThemedSurfaceRole,
    val shape: Shape,
    val containerColor: Color,
    val borderColor: Color?,
)

@Immutable
data class ThemedInlineStatusBannerForegroundColors(
    val contentColor: Color,
    val iconTint: Color,
)

@Immutable
data class ThemedInlineStatusBannerStyle(
    val role: ThemedSurfaceRole,
    val shape: Shape,
    val containerColor: Color,
    val borderColor: Color?,
    val contentColor: Color,
    val iconTint: Color,
)

fun resolveThemedInlineStatusBannerSurfaceStyle(
    tone: StatusBadgeTone,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    linkpointColors: LinkpointColors,
): ThemedInlineStatusBannerSurfaceStyle {
    val colors = resolveThemedInlineStatusBannerColors(
        tone = tone,
        look = look,
        cs = colorScheme,
        lp = linkpointColors,
    )
    val usesCardRule = look.look.card == CardStyle.RULE || look.look.card == CardStyle.QUIET
    val borderColor = if (look.look.card == CardStyle.TONAL && !look.highContrast) null else colors.borderColor
    val calibratedContainerColor = if (
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        !look.highContrast &&
        look.frostedCardEnvelope.isNotEmpty() &&
        colors.containerColor != Color.Unspecified &&
        colors.containerColor.alpha > 0f &&
        colors.containerColor.alpha < 1f
    ) {
        val anchorInk = if (linkpointColors.isLight) ColorContrast.BLACK else ColorContrast.WHITE
        val floor = look.textFloor
        fun supportsFloor(alpha: Float): Boolean {
            val tint = colors.containerColor.copy(alpha = alpha)
            return look.frostedCardEnvelope.all { bg ->
                ColorContrast.contrastRatio(anchorInk, ColorContrast.compositeOver(tint, bg)) >= floor
            }
        }
        if (supportsFloor(colors.containerColor.alpha)) {
            colors.containerColor
        } else {
            var lo = 0f
            var hi = colors.containerColor.alpha
            repeat(12) {
                val mid = (lo + hi) * 0.5f
                if (supportsFloor(mid)) lo = mid else hi = mid
            }
            colors.containerColor.copy(alpha = lo)
        }
    } else {
        colors.containerColor
    }
    return ThemedInlineStatusBannerSurfaceStyle(
        role = if (usesCardRule) ThemedSurfaceRole.CARD else ThemedSurfaceRole.TILE,
        shape = if (usesCardRule) look.cardShape else look.tileShape,
        containerColor = calibratedContainerColor,
        borderColor = borderColor,
    )
}

fun resolveThemedInlineStatusBannerForegroundColors(
    tone: StatusBadgeTone,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    linkpointColors: LinkpointColors,
    inFrostedHost: Boolean = false,
    containerColor: Color = Color.Unspecified,
    hostBackdropColor: Color? = null,
    inAeroGlossHost: Boolean = false,
): ThemedInlineStatusBannerForegroundColors {
    val rawContentColor = when (tone) {
        StatusBadgeTone.ERROR -> colorScheme.error
        StatusBadgeTone.WARNING -> colorScheme.onSurface
        StatusBadgeTone.POSITIVE -> colorScheme.onSurface
        StatusBadgeTone.PRIMARY -> colorScheme.primary
        StatusBadgeTone.NEUTRAL -> colorScheme.onSurfaceVariant
    }
    val hasFrostedEnvelope = !look.highContrast && inFrostedHost && look.frostedCardEnvelope.isNotEmpty()
    val isRuleOrQuietCard = look.look.card == CardStyle.RULE || look.look.card == CardStyle.QUIET
    val contrastBackgrounds = if (hasFrostedEnvelope) {
        if (containerColor != Color.Unspecified && containerColor.alpha > 0f && containerColor.alpha < 1f) {
            (
                look.frostedCardEnvelope + look.frostedCardEnvelope.map { bg ->
                    ColorContrast.compositeOver(containerColor, bg)
                }
                ).distinct()
        } else {
            look.frostedCardEnvelope
        }
    } else {
        val normalizedContainer = containerColor.takeIf { it != Color.Unspecified }?.let { raw ->
            resolveThemedSurfaceContainerColor(
                look = look,
                colorScheme = colorScheme,
                role = if (isRuleOrQuietCard) ThemedSurfaceRole.CARD else ThemedSurfaceRole.TILE,
                containerColor = raw,
            )
        }
        val baseBackgrounds = if (
            hostBackdropColor == null &&
            normalizedContainer != null &&
            normalizedContainer != Color.Unspecified &&
            normalizedContainer.alpha > 0f &&
            normalizedContainer.alpha < 1f
        ) {
            listOf(
                colorScheme.surface,
                colorScheme.surfaceContainerHigh,
                colorScheme.surfaceContainerHighest,
            ).map { bg ->
                ColorContrast.compositeOver(normalizedContainer, bg)
            }.distinct()
        } else {
            listOf(
                resolveEffectiveHostBackdropColor(
                    containerColor = normalizedContainer,
                    parentBackdropColor = hostBackdropColor,
                    fallbackSurface = colorScheme.surface,
                ),
            )
        }
        when {
            !look.highContrast && (inAeroGlossHost || look.surfaceTreatment == SurfaceTreatment.GLOSS) -> {
                val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, linkpointColors)
                (
                    baseBackgrounds + baseBackgrounds.map { bg ->
                        ColorContrast.aeroGlossCompositedSurface(
                            base = bg,
                            highlight = glossHighlight,
                        )
                    }
                    ).distinct()
            }

            !look.highContrast && look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> {
                baseBackgrounds.flatMap { bg ->
                    val opaqueBg = bg.copy(alpha = 1f)
                    val isLightBackdrop = ColorContrast.isLightSurface(opaqueBg)
                    val porcelainHighlight = ColorContrast.aquaPorcelainHighlightFor(
                        colorScheme = colorScheme,
                        isLightBackdrop = isLightBackdrop,
                        specularHighlight = look.specularHighlight,
                    )
                    ColorContrast.aquaPorcelainCompositeEnvelope(
                        base = opaqueBg,
                        highlight = porcelainHighlight,
                        shadow = colorScheme.scrim,
                        isLightBackdrop = isLightBackdrop,
                    )
                }.distinct()
            }

            else -> baseBackgrounds
        }
    }
    val contentColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawContentColor,
        backgrounds = contrastBackgrounds,
        minRatio = look.textFloor,
    )
    val rawIconTint = when (tone) {
        StatusBadgeTone.WARNING -> linkpointColors.warn
        StatusBadgeTone.POSITIVE -> linkpointColors.ok
        else -> contentColor
    }
    val iconTint = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawIconTint,
        backgrounds = contrastBackgrounds,
        minRatio = look.chromeFloor,
    )
    return ThemedInlineStatusBannerForegroundColors(
        contentColor = contentColor,
        iconTint = iconTint,
    )
}

fun resolveThemedInlineStatusBannerVerticalPadding(
    densityTokens: ResolvedDensityTokens,
    hasTrailingAction: Boolean,
    hasBottomAction: Boolean,
): Dp = if (hasTrailingAction && !hasBottomAction) {
    densityTokens.compactSpacing
} else {
    densityTokens.rowVerticalPadding
}

fun resolveThemedInlineStatusBannerHorizontalPadding(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    surfaceStyle: ThemedInlineStatusBannerSurfaceStyle,
): Dp {
    val effectiveContainer = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = colorScheme,
        role = surfaceStyle.role,
        containerColor = surfaceStyle.containerColor,
    )
    return resolveThemedCardRuleAwareHorizontalPadding(
        look = look,
        defaultHorizontal = look.densityTokens.screenPadding,
        containerColor = effectiveContainer,
    )
}

fun resolveThemedInlineStatusBannerStyle(
    tone: StatusBadgeTone,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    linkpointColors: LinkpointColors,
    inFrostedHost: Boolean = false,
    hostBackdropColor: Color? = null,
    inAeroGlossHost: Boolean = false,
): ThemedInlineStatusBannerStyle {
    val surface = resolveThemedInlineStatusBannerSurfaceStyle(
        tone = tone,
        look = look,
        colorScheme = colorScheme,
        linkpointColors = linkpointColors,
    )
    val foreground = resolveThemedInlineStatusBannerForegroundColors(
        tone = tone,
        look = look,
        colorScheme = colorScheme,
        linkpointColors = linkpointColors,
        inFrostedHost = inFrostedHost,
        containerColor = surface.containerColor,
        hostBackdropColor = hostBackdropColor,
        inAeroGlossHost = inAeroGlossHost,
    )
    return ThemedInlineStatusBannerStyle(
        role = surface.role,
        shape = surface.shape,
        containerColor = surface.containerColor,
        borderColor = surface.borderColor,
        contentColor = foreground.contentColor,
        iconTint = foreground.iconTint,
    )
}

/**
 * Shared theme-aware inline status banner applying [Modifier.linkpointAssertiveAlert]
 * (`LiveRegionMode.Assertive`, default when [tone] is [StatusBadgeTone.ERROR]) or
 * [Modifier.linkpointPoliteStatus] (`LiveRegionMode.Polite`, default for non-error tones) per
 * WCAG 2.2 SC 4.1.3 & SC 3.3.1 (Techniques ARIA19 & ARIA22), with optional [title] (optionally
 * marked as a programmatic heading via [markTitleAsHeading]), bounded [messageMaxLines] (ellipsized
 * when bounded), [leadingContent] (replacing [icon] for inline progress loaders), [trailingAction]
 * (for inline refresh or clear buttons), [bottomAction] (for full-width retry or override
 * buttons), and [adaptiveActions] (placing actions inline on wide viewports and stacking them in
 * a wrapping bottom row when [isCompactActionBarSpace] is true) slots.
 */
@Composable
fun ThemedInlineStatusBanner(
    message: String,
    modifier: Modifier = Modifier,
    tone: StatusBadgeTone = StatusBadgeTone.ERROR,
    icon: ImageVector? = LinkpointIcons.Status.BadgeAlert,
    leadingContent: (@Composable () -> Unit)? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodySmall,
    liveRegionMode: LiveRegionMode? = resolveThemedInlineStatusBannerLiveRegionMode(tone),
    liveRegionAnnouncement: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    bottomAction: (@Composable () -> Unit)? = null,
    title: String? = null,
    titleStyle: TextStyle = MaterialTheme.typography.titleSmall,
    markTitleAsHeading: Boolean = false,
    messageMaxLines: Int = Int.MAX_VALUE,
    titleModifier: Modifier = Modifier,
    messageModifier: Modifier = Modifier,
    adaptiveActions: (@Composable FlowRowScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val hostBackdropColor = LocalThemedSurfaceBackdropColor.current
    val surfaceStyle = resolveThemedInlineStatusBannerSurfaceStyle(
        tone = tone,
        look = look,
        colorScheme = cs,
        linkpointColors = lp,
    )
    val liveRegionModifier = when (liveRegionMode) {
        LiveRegionMode.Assertive -> Modifier.linkpointAssertiveAlert(
            announcement = liveRegionAnnouncement,
            mergeDescendants = true,
        )

        LiveRegionMode.Polite -> Modifier.linkpointPoliteStatus(
            announcement = liveRegionAnnouncement,
            mergeDescendants = true,
        )

        else -> Modifier
    }

    ThemedSurface(
        role = surfaceStyle.role,
        shape = surfaceStyle.shape,
        containerColor = surfaceStyle.containerColor,
        borderColor = surfaceStyle.borderColor,
        modifier = modifier
            .fillMaxWidth()
            .then(liveRegionModifier),
    ) {
        val innerCs = MaterialTheme.colorScheme
        val innerLp = LocalLinkpoint.current
        val innerLook = LocalLinkpointLook.current
        val foreground = resolveThemedInlineStatusBannerForegroundColors(
            tone = tone,
            look = innerLook,
            colorScheme = innerCs,
            linkpointColors = innerLp,
            inFrostedHost = LocalFrostedBackdropHost.current,
            containerColor = surfaceStyle.containerColor,
            hostBackdropColor = hostBackdropColor,
            inAeroGlossHost = LocalAeroGlossHost.current,
        )
        val horizontalPad = resolveThemedInlineStatusBannerHorizontalPadding(
            look = innerLook,
            colorScheme = innerCs,
            surfaceStyle = surfaceStyle,
        )
        val messageOverflow = if (messageMaxLines < Int.MAX_VALUE) {
            TextOverflow.Ellipsis
        } else {
            TextOverflow.Clip
        }
        val bannerLeadAndCopy: @Composable RowScope.() -> Unit = {
            if (leadingContent != null) {
                leadingContent()
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = foreground.iconTint,
                    modifier = Modifier.size(ThemedInlineStatusBannerDefaults.ICON_SIZE),
                )
            }
            if (title != null) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(innerLook.densityTokens.microSpacing),
                ) {
                    Text(
                        text = title,
                        style = titleStyle,
                        fontWeight = FontWeight.SemiBold,
                        color = foreground.contentColor,
                        modifier = titleModifier.then(
                            if (markTitleAsHeading) Modifier.linkpointHeading() else Modifier,
                        ),
                    )
                    Text(
                        text = message,
                        style = textStyle,
                        color = foreground.contentColor,
                        maxLines = messageMaxLines,
                        overflow = messageOverflow,
                        modifier = messageModifier,
                    )
                }
            } else {
                Text(
                    text = message,
                    style = textStyle,
                    color = foreground.contentColor,
                    maxLines = messageMaxLines,
                    overflow = messageOverflow,
                    modifier = Modifier.weight(1f).then(messageModifier),
                )
            }
        }
        val actionSpacing = innerLook.densityTokens.listSpacing
        val actionRowVerticalSpacing = (actionSpacing / 2).coerceAtLeast(4.dp)
        CompositionLocalProvider(LocalContentColor provides foreground.contentColor) {
            if (adaptiveActions != null) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stackAdaptiveActions = isCompactActionBarSpace(
                        maxWidth = maxWidth,
                        fontScale = currentEffectiveFontScale(),
                    )
                    val verticalPad = resolveThemedInlineStatusBannerVerticalPadding(
                        densityTokens = densityTokens,
                        hasTrailingAction = trailingAction != null || !stackAdaptiveActions,
                        hasBottomAction = bottomAction != null || stackAdaptiveActions,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = horizontalPad, vertical = verticalPad),
                        verticalArrangement = Arrangement.spacedBy(actionSpacing),
                    ) {
                        if (!stackAdaptiveActions) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                            ) {
                                bannerLeadAndCopy()
                                ThemedFlowActionRow(
                                    fillMaxWidth = false,
                                    horizontalSpacing = actionSpacing,
                                    verticalSpacing = actionRowVerticalSpacing,
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                    content = adaptiveActions,
                                )
                                trailingAction?.invoke()
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                            ) {
                                bannerLeadAndCopy()
                                trailingAction?.invoke()
                            }
                            ThemedFlowActionRow(
                                fillMaxWidth = true,
                                horizontalSpacing = actionSpacing,
                                verticalSpacing = actionRowVerticalSpacing,
                                horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                                itemVerticalAlignment = Alignment.CenterVertically,
                                content = adaptiveActions,
                            )
                        }
                        bottomAction?.invoke()
                    }
                }
            } else {
                val verticalPad = resolveThemedInlineStatusBannerVerticalPadding(
                    densityTokens = densityTokens,
                    hasTrailingAction = trailingAction != null,
                    hasBottomAction = bottomAction != null,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPad, vertical = verticalPad),
                    verticalArrangement = Arrangement.spacedBy(actionSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(actionSpacing),
                    ) {
                        bannerLeadAndCopy()
                        trailingAction?.invoke()
                    }
                    bottomAction?.invoke()
                }
            }
        }
    }
}

/**
 * Lightweight, collapsed-by-default disclosure that keeps raw protocol capability identifiers out
 * of default user-facing banners while letting estate managers and support reporters inspect the
 * missing capability name on demand.
 */
@Composable
fun CapabilityTechnicalDetailsDisclosure(
    missingCapability: String,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "capability_technical_details",
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val performUiAudio = rememberUiAudioPerformer()
    var expanded by remember(missingCapability) { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
    ) {
        ThemedButton(
            onClick = {
                val nextExpanded = !expanded
                expanded = nextExpanded
                LinkpointUiAudio.performToggle(performUiAudio, nextExpanded)
            },
            variant = ThemedButtonVariant.TEXT,
            playInteractionSound = false,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("${testTagPrefix}_toggle"),
        ) {
            Icon(
                imageVector = if (expanded) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(look.densityTokens.microSpacing))
            Text(
                text = stringResource(
                    if (expanded) {
                        UiComponentsR.string.technical_details_hide
                    } else {
                        UiComponentsR.string.technical_details_show
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (expanded) {
            Text(
                text = stringResource(
                    UiComponentsR.string.technical_details_missing_capability,
                    missingCapability,
                ),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily),
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("${testTagPrefix}_body"),
            )
        }
    }
}
