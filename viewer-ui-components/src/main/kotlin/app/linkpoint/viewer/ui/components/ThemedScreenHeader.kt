package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ScreenHeaderBevelStyle
import app.linkpoint.viewer.theme.ScreenHeaderDividerStyle
import app.linkpoint.viewer.theme.ScreenHeaderStyle
import app.linkpoint.viewer.theme.ScreenHeaderSubtitlePresentation
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.borderStroke
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.safeTopBarPadding

/** Font-scale threshold at or above which [ThemedScreenHeader] collapses to single-line mode. */
const val SCREEN_HEADER_COMPACT_FONT_SCALE: Float = 1.3f

/** Narrow viewport width below which [ThemedScreenHeader] collapses to single-line mode. */
val SCREEN_HEADER_COMPACT_WIDTH_BREAKPOINT: Dp = 360.dp

/** Minimum height floor of a collapsed single-line [ThemedScreenHeader] when single-line text fits. */
val SCREEN_HEADER_COMPACT_MIN_HEIGHT: Dp = 48.dp

/** Maximum height ceiling of a collapsed single-line [ThemedScreenHeader] when single-line text fits. */
val SCREEN_HEADER_COMPACT_MAX_HEIGHT: Dp = 52.dp

private val SCREEN_HEADER_LED_WELL_HORIZONTAL_PADDING: Dp = 6.dp
private val SCREEN_HEADER_LED_WELL_VERTICAL_PADDING: Dp = 3.dp

/** Resolved height bounds for a collapsed single-line [ThemedScreenHeader]. */
data class ScreenHeaderCompactHeightBounds(
    val minHeight: Dp,
    val maxHeight: Dp,
)

/**
 * Pure policy helper deciding whether [ThemedScreenHeader] should collapse to a compact
 * single-line layout (hiding inline subtitles and clamping header height).
 */
fun shouldCollapseScreenHeader(
    collapseToSingleLine: Boolean,
    fontScale: Float,
    availableWidthDp: Dp = Dp.Unspecified,
    compactOnNarrowOrLargeFont: Boolean = true,
): Boolean {
    if (collapseToSingleLine) return true
    if (!compactOnNarrowOrLargeFont) return false
    if (fontScale >= SCREEN_HEADER_COMPACT_FONT_SCALE) return true
    return availableWidthDp != Dp.Unspecified && availableWidthDp < SCREEN_HEADER_COMPACT_WIDTH_BREAKPOINT
}

/**
 * Resolves compact single-line height bounds for [ThemedScreenHeader] without linearly scaling
 * the touch-target floor/ceiling by font scale. Bounds remain anchored to
 * [compactMinHeightFloor]..[compactMaxHeightCeiling] when single-line text plus vertical padding
 * fits, and expand smoothly only when [scaledTitleLineHeightDp] + [verticalPaddingDp] exceeds them.
 */
fun resolveCompactScreenHeaderHeightBounds(
    minHeight: Dp,
    scaledTitleLineHeightDp: Dp,
    verticalPaddingDp: Dp = 0.dp,
    compactMinHeightFloor: Dp = SCREEN_HEADER_COMPACT_MIN_HEIGHT,
    compactMaxHeightCeiling: Dp = SCREEN_HEADER_COMPACT_MAX_HEIGHT,
): ScreenHeaderCompactHeightBounds {
    val baseCompactMinHeight = minOf(compactMinHeightFloor, minHeight)
    val requiredTextHeightDp = scaledTitleLineHeightDp.coerceAtLeast(0.dp) +
        verticalPaddingDp.coerceAtLeast(0.dp)
    val compactMinHeight = baseCompactMinHeight.coerceAtLeast(requiredTextHeightDp)
    val compactMaxHeight = compactMaxHeightCeiling.coerceAtLeast(compactMinHeight)
    return ScreenHeaderCompactHeightBounds(
        minHeight = compactMinHeight,
        maxHeight = compactMaxHeight,
    )
}

/**
 * Shared screen header composable driven by [LookResolver.resolveScreenHeaderStyle] and the
 * active [HeadStyle] (`STACK`, `SWEEP`, `PIVOT`, `RULE`, `EDITORIAL`, `TITLEBAR`).
 *
 * Aligns with `linkpoint-design/docs/react/src/components/Header.jsx` while preserving:
 * - TalkBack heading semantics (`Modifier.semantics { heading() }`) on the title
 * - Minimum `48.dp` touch targets on leading back navigation
 * - WCAG AA contrast via [LookResolver.headerColorsFor] and `ColorContrast`
 * - Compact single-line height collapse on narrow viewports or large font scales (`>= 1.3f`)
 * - Optional container/divider opt-out and slot overrides for shell chrome hosts
 */
@Composable
fun ThemedScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backContentDescription: String? = null,
    backButtonTestTag: String? = null,
    playBackInteractionSound: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingActions: (@Composable () -> Unit)? = null,
    contentModifier: Modifier = Modifier,
    titleSlotTestTag: String = "themed_screen_header_title_slot",
    titleTestTag: String? = null,
    subtitleTestTag: String? = null,
    dividerTestTag: String? = null,
    editorialDividerTestTag: String? = null,
    contentPadding: PaddingValues? = null,
    applyDefaultContentPadding: Boolean = true,
    minHeight: Dp = 64.dp,
    collapseToSingleLine: Boolean = false,
    compactOnNarrowOrLargeFont: Boolean = true,
    applySafeTopBarPadding: Boolean = false,
    wrapInReadingMeasure: Boolean = false,
    reportPanelSpineHeaderHeight: Boolean = false,
    showContainerBackground: Boolean = true,
    showDivider: Boolean = true,
    showHeadDecorators: Boolean = showContainerBackground,
    styleOverride: ScreenHeaderStyle? = null,
    titleStyleOverride: TextStyle? = null,
    titleColorOverride: Color = Color.Unspecified,
    titleFontWeightOverride: FontWeight? = null,
    titleLetterSpacingOverride: TextUnit = TextUnit.Unspecified,
    titleTextAlign: TextAlign? = null,
    titleContentDescription: String? = null,
    titleSemanticText: String? = null,
    titleTransformOverride: ((String) -> String)? = null,
    subtitleStyleOverride: TextStyle? = null,
    subtitleColorOverride: Color = Color.Unspecified,
    subtitleFontWeightOverride: FontWeight? = null,
    subtitleMaxLines: Int = 1,
    subtitleMaxWidth: Dp = Dp.Unspecified,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedBackdropHost = LocalFrostedBackdropHost.current

    val resolvedStyle = styleOverride ?: LookResolver.resolveScreenHeaderStyle(
        layout = layout,
        colorScheme = cs,
        typography = typography,
        accentColor = cs.primary,
        extra = lp,
        highContrast = look.highContrast,
    )

    val useFrostedHost = showContainerBackground &&
        resolvedStyle.useFrostedBackdrop &&
        !inFrostedBackdropHost &&
        glassEnabled &&
        !look.highContrast &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED
    val suppressOpaqueBackgroundInsideFrostedHost = showContainerBackground &&
        resolvedStyle.useFrostedBackdrop &&
        inFrostedBackdropHost &&
        glassEnabled &&
        !look.highContrast &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED

    val reportHeaderHeight = if (reportPanelSpineHeaderHeight) {
        LocalPanelSpineHeaderHeightReporter.current
    } else {
        null
    }

    val effectiveTitleColor = when {
        titleColorOverride != Color.Unspecified -> titleColorOverride
        showContainerBackground -> resolvedStyle.contentColor
        else -> Color.Unspecified
    }
    val effectiveSubtitleColor = if (subtitleColorOverride != Color.Unspecified) {
        subtitleColorOverride
    } else {
        resolvedStyle.subtitleColor
    }
    val effectiveSubtitleStyle = subtitleStyleOverride ?: resolvedStyle.subtitleStyle
    val formattedTitle = titleTransformOverride?.invoke(title) ?: resolvedStyle.formatTitle(title)
    val effectiveTitleSemanticText = titleSemanticText ?: if (formattedTitle != title) title else null

    val effectiveContainerModifier = (if (useFrostedHost) Modifier else modifier)
        .fillMaxWidth()
        .then(
            if (showContainerBackground && !useFrostedHost && !suppressOpaqueBackgroundInsideFrostedHost) {
                Modifier.background(resolvedStyle.containerColor)
            } else {
                Modifier
            },
        )
        .then(
            when {
                showHeadDecorators &&
                    (resolvedStyle.bevelStyle == ScreenHeaderBevelStyle.SHARP_RETRO || resolvedStyle.useRaisedBevel) ->
                    Modifier.retroBevelChrome(look = look, polarity = RetroBevelPolarity.RAISED)

                showContainerBackground &&
                    showHeadDecorators &&
                    resolvedStyle.bevelStyle == ScreenHeaderBevelStyle.ROUNDED_TACTILE &&
                    !look.highContrast ->
                    Modifier.roundedTactileBevel(
                        cornerRadius = 0.dp,
                        bottomCornerRadius = 0.dp,
                        raised = true,
                        drawRim = false,
                        omitBottomEdgeWhenFlat = true,
                    )

                else -> Modifier
            },
        )
        .then(
            if (reportHeaderHeight != null) {
                Modifier.onSizeChanged { reportHeaderHeight(it.height) }
            } else {
                Modifier
            },
        )

    val renderWithWidth: @Composable (Dp) -> Unit = { availableWidthDp ->
        val density = LocalDensity.current
        val effectiveFontScale = currentEffectiveFontScale().coerceAtLeast(1f)
        val isCompact = shouldCollapseScreenHeader(
            collapseToSingleLine = collapseToSingleLine,
            fontScale = effectiveFontScale,
            availableWidthDp = availableWidthDp,
            compactOnNarrowOrLargeFont = compactOnNarrowOrLargeFont,
        )
        val baseTitleStyle = titleStyleOverride ?: if (isCompact) {
            resolvedStyle.compactTitleStyle
        } else {
            resolvedStyle.titleStyle
        }
        val scaledTitleLineHeightDp = with(density) {
            val lineHeight = baseTitleStyle.lineHeight
            when {
                lineHeight.isSp -> lineHeight.toDp()
                baseTitleStyle.fontSize.isSp -> baseTitleStyle.fontSize.toDp() * 1.25f
                else -> 0.dp
            }
        }
        val resolvedPadding = contentPadding ?: if (applyDefaultContentPadding) {
            PaddingValues(horizontal = densityTokens.listSpacing)
        } else {
            null
        }
        val verticalPaddingDp = if (resolvedPadding != null) {
            resolvedPadding.calculateTopPadding() + resolvedPadding.calculateBottomPadding()
        } else {
            0.dp
        }
        val compactHeightBounds = resolveCompactScreenHeaderHeightBounds(
            minHeight = minHeight,
            scaledTitleLineHeightDp = scaledTitleLineHeightDp,
            verticalPaddingDp = verticalPaddingDp,
        )

        val renderRow: @Composable () -> Unit = {
            val rowModifier = if (isCompact) {
                Modifier
                    .fillMaxWidth()
                    .then(contentModifier)
                    .heightIn(min = compactHeightBounds.minHeight, max = compactHeightBounds.maxHeight)
                    .then(if (resolvedPadding != null) Modifier.padding(resolvedPadding) else Modifier)
            } else {
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = minHeight)
                    .then(contentModifier)
                    .then(if (resolvedPadding != null) Modifier.padding(resolvedPadding) else Modifier)
            }

            Row(
                modifier = rowModifier,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showHeadDecorators && resolvedStyle.showSweepEndcaps) {
                    val capColor = ColorContrast.blend(
                        resolvedStyle.opaqueReferenceBackground,
                        if (effectiveTitleColor != Color.Unspecified) effectiveTitleColor else resolvedStyle.contentColor,
                        0.24f,
                    )
                    Box(
                        modifier = Modifier
                            .padding(end = densityTokens.compactSpacing)
                            .width(18.dp)
                            .height(18.dp)
                            .clip(look.badgeShape)
                            .background(capColor)
                            .testTag("themed_screen_header_sweep_leading_cap"),
                    )
                }

                if (leadingContent != null) {
                    leadingContent()
                } else if (onBack != null) {
                    ThemedScreenHeaderBackButton(
                        onBack = onBack,
                        playInteractionSound = playBackInteractionSound,
                        backContentDescription = backContentDescription,
                        backButtonTestTag = backButtonTestTag,
                        resolvedStyle = resolvedStyle,
                        effectiveTitleColor = effectiveTitleColor,
                    )
                }

                val hasLeading = leadingContent != null || onBack != null
                if (hasLeading && applyDefaultContentPadding && contentPadding == null) {
                    Spacer(Modifier.width(densityTokens.microSpacing))
                }

                val usesDecoratedSubtitleSlot = showHeadDecorators && (
                    resolvedStyle.headStyle == HeadStyle.RULE ||
                        resolvedStyle.subtitlePresentation != ScreenHeaderSubtitlePresentation.INLINE
                    )
                val showSubtitleInline = !isCompact && !subtitle.isNullOrBlank() && !usesDecoratedSubtitleSlot

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clipToBounds()
                        .testTag(titleSlotTestTag),
                ) {
                    ThemedScreenHeaderTitleWithOptionalDot(
                        showLeadingDot = showHeadDecorators && resolvedStyle.showLeadingDotIndicator,
                        dotColor = resolvedStyle.leadingDotColor,
                        showDotGlow = !look.highContrast && glassEnabled,
                        text = formattedTitle,
                        style = baseTitleStyle,
                        color = effectiveTitleColor,
                        fontWeight = titleFontWeightOverride,
                        letterSpacing = titleLetterSpacingOverride,
                        textAlign = titleTextAlign,
                        contentDescription = titleContentDescription,
                        semanticText = effectiveTitleSemanticText,
                        titleTestTag = titleTestTag,
                    )
                    if (showSubtitleInline) {
                        val resolvedSubtitleMaxLines = subtitleMaxLines.coerceAtLeast(1)
                        Text(
                            text = subtitle.orEmpty(),
                            modifier = Modifier
                                .then(
                                    if (subtitleMaxWidth != Dp.Unspecified) {
                                        Modifier.widthIn(max = subtitleMaxWidth)
                                    } else {
                                        Modifier
                                    },
                                )
                                .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier),
                            style = effectiveSubtitleStyle,
                            color = effectiveSubtitleColor,
                            fontWeight = subtitleFontWeightOverride,
                            maxLines = resolvedSubtitleMaxLines,
                            overflow = if (resolvedSubtitleMaxLines == 1) {
                                TextOverflow.Ellipsis
                            } else {
                                TextOverflow.Clip
                            },
                        )
                    }
                }

                if (trailingActions != null) {
                    Spacer(Modifier.width(densityTokens.listSpacing))
                    trailingActions()
                }

                if (showHeadDecorators && resolvedStyle.showSweepEndcaps) {
                    val capColor = ColorContrast.blend(
                        resolvedStyle.opaqueReferenceBackground,
                        if (effectiveTitleColor != Color.Unspecified) effectiveTitleColor else resolvedStyle.contentColor,
                        0.24f,
                    )
                    Box(
                        modifier = Modifier
                            .padding(start = densityTokens.compactSpacing)
                            .width(24.dp)
                            .height(18.dp)
                            .clip(look.badgeShape)
                            .background(capColor)
                            .testTag("themed_screen_header_sweep_trailing_cap"),
                    )
                }
            }
        }

        val renderInnerColumn: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (applySafeTopBarPadding) Modifier.safeTopBarPadding() else Modifier),
            ) {
                if (!isCompact && showHeadDecorators && resolvedStyle.showTopRule) {
                    ThemedScreenHeaderTopRule(style = resolvedStyle)
                }

                if (effectiveTitleColor != Color.Unspecified) {
                    CompositionLocalProvider(LocalContentColor provides effectiveTitleColor) {
                        renderRow()
                    }
                } else {
                    renderRow()
                }

                // Art Deco RULE renders subtitle centered and uppercase below the header row.
                if (!isCompact && !subtitle.isNullOrBlank() && showHeadDecorators && resolvedStyle.headStyle == HeadStyle.RULE) {
                    val resolvedSubtitleMaxLines = subtitleMaxLines.coerceAtLeast(1)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = densityTokens.screenPadding,
                                end = densityTokens.screenPadding,
                                top = 2.dp,
                                bottom = densityTokens.compactSpacing,
                            )
                            .testTag("themed_screen_header_rule_subtitle_row"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = subtitle.uppercase(),
                            modifier = Modifier
                                .then(
                                    if (subtitleMaxWidth != Dp.Unspecified) {
                                        Modifier.widthIn(max = subtitleMaxWidth)
                                    } else {
                                        Modifier.fillMaxWidth()
                                    },
                                )
                                .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier),
                            style = effectiveSubtitleStyle,
                            color = effectiveSubtitleColor,
                            fontWeight = subtitleFontWeightOverride,
                            textAlign = TextAlign.Center,
                            maxLines = resolvedSubtitleMaxLines,
                            overflow = if (resolvedSubtitleMaxLines == 1) {
                                TextOverflow.Ellipsis
                            } else {
                                TextOverflow.Clip
                            },
                        )
                    }
                }

                // Dispatch decorated below-row subtitle slots on ScreenHeaderSubtitlePresentation.
                if (!isCompact && !subtitle.isNullOrBlank() && showHeadDecorators && resolvedStyle.headStyle != HeadStyle.RULE) {
                    val resolvedSubtitleMaxLines = subtitleMaxLines.coerceAtLeast(1)
                    when (resolvedStyle.subtitlePresentation) {
                        ScreenHeaderSubtitlePresentation.INLINE -> Unit

                        ScreenHeaderSubtitlePresentation.RECESSED_STRIP -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(resolvedStyle.subtitleContainerColor)
                                    .padding(horizontal = densityTokens.listSpacing, vertical = densityTokens.microSpacing)
                                    .testTag("themed_screen_header_titlebar_subtitle_strip"),
                            ) {
                                Text(
                                    text = subtitle,
                                    style = effectiveSubtitleStyle,
                                    color = effectiveSubtitleColor,
                                    fontWeight = subtitleFontWeightOverride,
                                    maxLines = resolvedSubtitleMaxLines,
                                    overflow = if (resolvedSubtitleMaxLines == 1) {
                                        TextOverflow.Ellipsis
                                    } else {
                                        TextOverflow.Clip
                                    },
                                    modifier = Modifier
                                        .then(
                                            if (subtitleMaxWidth != Dp.Unspecified) {
                                                Modifier.widthIn(max = subtitleMaxWidth)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier),
                                )
                            }
                        }

                        ScreenHeaderSubtitlePresentation.SUNKEN_LED_WELL -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = densityTokens.listSpacing,
                                        end = densityTokens.listSpacing,
                                        bottom = densityTokens.compactSpacing,
                                    ),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(resolvedStyle.subtitleContainerColor)
                                        .retroBevelChrome(look = look, polarity = RetroBevelPolarity.SUNKEN)
                                        .padding(
                                            horizontal = SCREEN_HEADER_LED_WELL_HORIZONTAL_PADDING,
                                            vertical = SCREEN_HEADER_LED_WELL_VERTICAL_PADDING,
                                        )
                                        .testTag("themed_screen_header_led_subtitle_well"),
                                ) {
                                    Text(
                                        text = subtitle,
                                        style = effectiveSubtitleStyle,
                                        color = effectiveSubtitleColor,
                                        fontWeight = subtitleFontWeightOverride,
                                        maxLines = resolvedSubtitleMaxLines,
                                        overflow = if (resolvedSubtitleMaxLines == 1) {
                                            TextOverflow.Ellipsis
                                        } else {
                                            TextOverflow.Clip
                                        },
                                        modifier = Modifier
                                            .then(
                                                if (subtitleMaxWidth != Dp.Unspecified) {
                                                    Modifier.widthIn(max = subtitleMaxWidth)
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .then(if (subtitleTestTag != null) Modifier.testTag(subtitleTestTag) else Modifier),
                                    )
                                }
                            }
                        }
                    }
                }

                if (showDivider) {
                    ThemedScreenHeaderDivider(
                        style = resolvedStyle,
                        dividerTestTag = dividerTestTag,
                        editorialDividerTestTag = editorialDividerTestTag,
                    )
                }
            }
        }

        if (wrapInReadingMeasure) {
            ResponsiveReadingChromeContainer {
                renderInnerColumn()
            }
        } else {
            renderInnerColumn()
        }
    }

    val renderContainerContent: @Composable () -> Unit = {
        val needsWidthMeasurement = compactOnNarrowOrLargeFont && !collapseToSingleLine
        if (needsWidthMeasurement) {
            BoxWithConstraints(modifier = effectiveContainerModifier) {
                renderWithWidth(maxWidth)
            }
        } else if (showContainerBackground || showHeadDecorators || reportHeaderHeight != null || modifier != Modifier) {
            Box(modifier = effectiveContainerModifier) {
                renderWithWidth(Dp.Unspecified)
            }
        } else {
            renderWithWidth(Dp.Unspecified)
        }
    }
    if (useFrostedHost) {
        ThemedScreenHeaderFrostedContainer(
            modifier = modifier,
            resolvedStyle = resolvedStyle,
            content = renderContainerContent,
        )
    } else {
        renderContainerContent()
    }
}

@Composable
private fun ThemedScreenHeaderFrostedContainer(
    modifier: Modifier,
    resolvedStyle: ScreenHeaderStyle,
    content: @Composable () -> Unit,
) {
    val lp = LocalLinkpoint.current
    Box(modifier = modifier.fillMaxWidth()) {
        ThemedFrostedGlassHost(
            active = true,
            cornerRadius = 0.dp,
            glassAlpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
            refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
            containerTint = resolvedStyle.containerColor,
            tintOverride = resolvedStyle.containerColor,
            rawContentColor = resolvedStyle.contentColor,
            drawRim = false,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("themed_screen_header_frosted_host"),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .align(Alignment.TopCenter)
                    .background(lp.specularHighlight.copy(alpha = if (lp.isLight) 0.35f else 0.14f))
                    .clearAndSetSemantics {
                        testTag = "themed_screen_header_frosted_specular_hairline"
                    },
            )
            content()
        }
    }
}

@Composable
private fun ThemedScreenHeaderBackButton(
    onBack: () -> Unit,
    playInteractionSound: Boolean,
    backContentDescription: String?,
    backButtonTestTag: String?,
    resolvedStyle: ScreenHeaderStyle,
    effectiveTitleColor: Color,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val minBackTarget = densityTokens.minTouchTarget.coerceAtLeast(48.dp)
    val backIconTint = if (effectiveTitleColor != Color.Unspecified) {
        effectiveTitleColor
    } else {
        LocalContentColor.current
    }
    ThemedIconButton(
        onClick = onBack,
        playInteractionSound = playInteractionSound,
        modifier = Modifier
            .defaultMinSize(
                minWidth = minBackTarget,
                minHeight = minBackTarget,
            )
            .then(if (backButtonTestTag != null) Modifier.testTag(backButtonTestTag) else Modifier),
    ) {
        if (resolvedStyle.useRoundedBorderedBackButton) {
            val backShape = RoundedCornerShape(resolvedStyle.backButtonCornerRadius)
            val backBorderWidth = if (look.highContrast) {
                layout.borderWidth.coerceAtLeast(2.dp)
            } else {
                layout.borderWidth.coerceAtLeast(1.dp)
            }
            ThemedSurface(
                shape = backShape,
                containerColor = resolvedStyle.backButtonContainerColor,
                border = layout.borderStroke(
                    color = resolvedStyle.backButtonBorderColor,
                    width = backBorderWidth,
                ),
                applySurfaceTreatment = false,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("themed_screen_header_psp_back_chrome"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Back,
                        contentDescription = backContentDescription,
                        tint = backIconTint,
                    )
                }
            }
        } else {
            Icon(
                imageVector = LinkpointIcons.Nav.Back,
                contentDescription = backContentDescription,
                tint = backIconTint,
            )
        }
    }
}

@Composable
private fun ThemedScreenHeaderTitleWithOptionalDot(
    showLeadingDot: Boolean,
    dotColor: Color,
    showDotGlow: Boolean,
    text: String,
    style: TextStyle,
    color: Color,
    fontWeight: FontWeight?,
    letterSpacing: TextUnit,
    textAlign: TextAlign?,
    contentDescription: String?,
    semanticText: String?,
    titleTestTag: String?,
) {
    if (showLeadingDot) {
        val densityTokens = LocalLinkpointDensity.current
        val dotShape = LocalLinkpointLook.current.hudStatusIndicatorShape
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .then(
                        if (showDotGlow) {
                            Modifier.drawBehind {
                                drawCircle(
                                    color = dotColor.copy(alpha = 0.35f),
                                    radius = size.minDimension * 0.9f,
                                )
                            }
                        } else {
                            Modifier
                        },
                    )
                    .clip(dotShape)
                    .background(dotColor, dotShape)
                    .clearAndSetSemantics {
                        testTag = "themed_screen_header_psp_dot"
                    },
            )
            Spacer(Modifier.width(densityTokens.compactSpacing))
            ThemedScreenHeaderTitleText(
                text = text,
                style = style,
                color = color,
                fontWeight = fontWeight,
                letterSpacing = letterSpacing,
                textAlign = textAlign,
                contentDescription = contentDescription,
                semanticText = semanticText,
                modifier = Modifier
                    .weight(1f, fill = textAlign != null)
                    .then(if (titleTestTag != null) Modifier.testTag(titleTestTag) else Modifier),
            )
        }
    } else {
        ThemedScreenHeaderTitleText(
            text = text,
            style = style,
            color = color,
            fontWeight = fontWeight,
            letterSpacing = letterSpacing,
            textAlign = textAlign,
            contentDescription = contentDescription,
            semanticText = semanticText,
            modifier = Modifier
                .then(if (textAlign != null) Modifier.fillMaxWidth() else Modifier)
                .then(if (titleTestTag != null) Modifier.testTag(titleTestTag) else Modifier),
        )
    }
}

@Composable
private fun ThemedScreenHeaderTitleText(
    text: String,
    style: TextStyle,
    color: Color,
    fontWeight: FontWeight?,
    letterSpacing: TextUnit,
    textAlign: TextAlign?,
    contentDescription: String?,
    semanticText: String?,
    modifier: Modifier = Modifier,
) {
    val headingModifier = if (semanticText != null) {
        modifier.clearAndSetSemantics {
            heading()
            this.text = AnnotatedString(semanticText)
            if (contentDescription != null) {
                this.contentDescription = contentDescription
            }
        }
    } else {
        modifier.semantics {
            heading()
            if (contentDescription != null) {
                this.contentDescription = contentDescription
            }
        }
    }
    Text(
        text = text,
        style = style,
        color = color,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        modifier = headingModifier,
    )
}

/**
 * Marks a screen or subscreen header title as a programmatic TalkBack heading and preserves the
 * original [rawTitle] in semantics whenever a casing transform (such as `ScreenHeaderCasing.UPPERCASE`)
 * alters [formattedTitle], matching [ThemedScreenHeader].
 */
fun Modifier.linkpointHeaderTitleSemantics(
    rawTitle: String,
    formattedTitle: String,
    isHeading: Boolean = true,
): Modifier = if (formattedTitle != rawTitle) {
    clearAndSetSemantics {
        if (isHeading) {
            heading()
        }
        this.text = AnnotatedString(rawTitle)
    }
} else if (isHeading) {
    semantics {
        heading()
    }
} else {
    this
}

@Composable
internal fun ThemedScreenHeaderTopRule(
    style: ScreenHeaderStyle,
) {
    ArtDecoRuleHeaderDivider(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("themed_screen_header_rule_top_bar"),
        metallic = LocalLinkpoint.current.metallic,
        fallbackAccent = MaterialTheme.colorScheme.primary,
        showSteppedTicks = true,
        surfaceBackground = style.opaqueReferenceBackground,
    )
}

@Composable
internal fun ThemedScreenHeaderDivider(
    style: ScreenHeaderStyle,
    dividerTestTag: String?,
    editorialDividerTestTag: String?,
) {
    when (style.dividerStyle) {
        ScreenHeaderDividerStyle.NONE -> Unit

        ScreenHeaderDividerStyle.SINGLE -> ThemedHorizontalDivider(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(dividerTestTag ?: "themed_screen_header_single_divider"),
            thickness = style.dividerThickness,
            color = style.dividerColor,
        )

        ScreenHeaderDividerStyle.DOUBLE_EDITORIAL -> ThemedHorizontalDivider(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(editorialDividerTestTag ?: dividerTestTag ?: "themed_screen_header_editorial_divider"),
            style = ThemedDividerStyle.DOUBLE_EDITORIAL,
        )

        ScreenHeaderDividerStyle.ART_DECO_RULE -> ArtDecoRuleHeaderDivider(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(dividerTestTag ?: "themed_screen_header_art_deco_divider"),
            metallic = LocalLinkpoint.current.metallic,
            fallbackAccent = MaterialTheme.colorScheme.primary,
            showSteppedTicks = true,
            surfaceBackground = style.opaqueReferenceBackground,
        )

        ScreenHeaderDividerStyle.STARGATE_TACTICAL_RULE -> StargateTacticalRuleDivider(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(dividerTestTag ?: "themed_screen_header_stargate_divider"),
            accentColor = style.accentBandColor,
            surfaceBackground = style.opaqueReferenceBackground,
        )

        ScreenHeaderDividerStyle.PIP_BOY_TELEMETRY_RULE -> PipBoyHeaderTelemetryRule(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .testTag(dividerTestTag ?: "themed_screen_header_pipboy_divider")
                .clearAndSetSemantics {},
            accentColor = style.accentBandColor,
            surfaceBackground = style.opaqueReferenceBackground,
        )
    }
}
