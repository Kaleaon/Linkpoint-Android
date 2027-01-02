package app.linkpoint.viewer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.theme.resolveSegmentedTextHairlineWidth
import app.linkpoint.viewer.ui.LocalCompactNavBarAvailableWidth
import app.linkpoint.viewer.ui.StargateChevronLockBar
import app.linkpoint.viewer.ui.currentLinkpointWindowClass
import app.linkpoint.viewer.ui.rememberCompactNavBarAvailableWidthDp
import app.linkpoint.viewer.ui.rememberShouldScrollCompactNavBar
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
private fun rememberSegmentedFillColors(
    animate: Boolean,
    selected: Boolean,
    enabled: Boolean,
    activeContainer: Color,
    inactiveContainer: Color,
    activeContent: Color,
    inactiveContent: Color,
    frostedPillStyle: FrostedSegmentedPillStyle?,
    macAquaContentColor: Color?,
    stateTokens: ThemedControlStateTokens,
): Pair<Color, Color> {
    val targetBg = if (selected) {
        if (enabled) activeContainer else stateTokens.chipDisabledSelectedContainerColor
    } else {
        inactiveContainer
    }
    val baseFg = if (selected) {
        frostedPillStyle?.activeContent ?: activeContent
    } else {
        frostedPillStyle?.inactiveContent ?: inactiveContent
    }
    val targetFg = macAquaContentColor ?: if (enabled) {
        baseFg
    } else if (selected) {
        stateTokens.chipDisabledSelectedContentColor
    } else {
        stateTokens.chipDisabledContentColor
    }
    if (!animate) return targetBg to targetFg
    val motion = rememberEffectiveLinkpointMotion()
    val toggleColorSpec = remember(motion) { motion.toggleSlideSpec<Color>() }
    val animatedBg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = toggleColorSpec,
        label = "segmented_fill_bg",
    )
    val animatedFg by animateColorAsState(
        targetValue = targetFg,
        animationSpec = toggleColorSpec,
        label = "segmented_fill_fg",
    )
    return if (motion.isMotionCollapsed) {
        targetBg to targetFg
    } else {
        animatedBg to animatedFg
    }
}

/**
 * Reusable theme-driven segmented selector backing [ThemedSegmentedSubViewBar] and inline
 * mode/filter selectors across the viewer.
 *
 * Driven by [LocalLinkpointLook] and [SegStyle]:
 * - [SegStyle.FILL]: filled pill/box segments with frosted/bevel/aqua/aero surface treatments.
 * - [SegStyle.PIVOT]: transparent lowercase pivot headers with bottom indicator.
 * - [SegStyle.TEXT]: transparent track (or [hudOverlaySurface] scrim when [useHudScrim] is true),
 *   a 1dp full-width bottom hairline, a 2dp active underline, and bold selected text weight.
 * - [NavChrome.PIP_BOY]: CRT rule dividers, solid inverted active segment, and `> ` prompt prefix.
 */
@Composable
fun <T> ThemedSegmentedSelector(
    options: List<ThemedSegmentedOption<T>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.Tab,
    fillMaxWidth: Boolean = true,
    scrollable: Boolean = fillMaxWidth && options.size > 3,
    wrapContentRows: Boolean = false,
    compact: Boolean = false,
    useHudScrim: Boolean = false,
    minTouchTargetHeight: Dp? = null,
    containerTestTag: String? = null,
    rowTestTag: String? = null,
    sound: UiInteractionSound = UiInteractionSound.TAB_SWITCH,
    hapticEffect: HapticEffect? = HapticEffect.SELECTION_TICK,
    drawBottomHairline: Boolean = true,
) {
    if (options.isEmpty()) return
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val aeroMode = rememberAeroControlSurfaceMode(look = look, glassEnabled = glassEnabled)

    val segStyle = look.look.seg
    val compactMetroPivot = compact || !currentLinkpointWindowClass().useWideRail
    val tokens = resolveSegmentedSelectorVisualTokens(
        look = look,
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        glassEnabled = glassEnabled,
        useHudScrim = useHudScrim,
        inFrostedHost = inFrostedHost,
        compactMetroPivot = compactMetroPivot,
    )
    val isPipBoy = tokens.isPipBoy
    val isFrostedFill = tokens.isFrostedFill
    val isFrostedMode = tokens.isFrostedMode
    val nestedInFrostedHost = tokens.nestedInFrostedHost
    val useFrostedGlass = tokens.useFrostedGlass
    val frostedPillStyle = tokens.frostedPillStyle
    val isMacAquaFill = tokens.isMacAquaFill
    val isCompactMetroPivot = tokens.isCompactMetroPivot
    val segShape = tokens.segShape
    val isRetroBevel = tokens.isRetroBevel
    val isSkeuomorphBevel = tokens.isSkeuomorphBevel
    val isStargateCommand = tokens.isStargateCommand
    val isCyberpunk = tokens.isCyberpunk
    val pipBoyRuleWidth = tokens.pipBoyRuleWidth
    val activeContainer = tokens.activeContainer
    val activeContent = tokens.activeContent
    val inactiveContainer = tokens.inactiveContainer
    val inactiveContent = tokens.inactiveContent
    val frostedOuterBorder = tokens.frostedOuterBorder
    val frostedActiveBorder = tokens.frostedActiveBorder
    val containerColor = tokens.containerColor
    val containerBorder = tokens.containerBorder
    val containerShape = tokens.containerShape

    val densityTokens = look.densityTokens
    val outerHorizontalPadding = when {
        !fillMaxWidth || isPipBoy || compact -> 0.dp
        segStyle == SegStyle.FILL -> densityTokens.listSpacing
        segStyle == SegStyle.PIVOT -> densityTokens.menuItemHorizontalPadding
        else -> densityTokens.listSpacing
    }
    val outerVerticalPadding = when {
        !fillMaxWidth || isPipBoy || compact || isCompactMetroPivot -> 0.dp
        segStyle == SegStyle.FILL -> densityTokens.controlVerticalPadding / 2
        segStyle == SegStyle.PIVOT -> densityTokens.controlVerticalPadding / 3
        else -> 0.dp
    }
    val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
    val bottomHairlineColor = tokens.bottomHairlineColor
    val containerModifier = modifier
        .then(if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier)
        .padding(horizontal = outerHorizontalPadding, vertical = outerVerticalPadding)
        .then(
            when {
                isStargateCommand -> Modifier.stargateTacticalFrameForSurface(
                    accentColor = cs.primary,
                    containerColor = if (containerColor.alpha > 0f) {
                        containerColor.copy(alpha = 1f)
                    } else {
                        cs.surfaceContainer.copy(alpha = 1f)
                    },
                    colorScheme = cs,
                    chamferSize = layout.cornerSmall.coerceAtLeast(4.dp),
                    showChevronNotches = false,
                    highContrast = effectiveHighContrast,
                )

                isCyberpunk -> Modifier.cyberpunkTacticalFrameForSurface(
                    accentColor = cs.primary,
                    containerColor = if (!useHudScrim && containerColor.alpha > 0f) {
                        containerColor.copy(alpha = 1f)
                    } else {
                        cs.surfaceContainer.copy(alpha = 1f)
                    },
                    colorScheme = cs,
                    cutSize = layout.cornerSmall.coerceAtLeast(4.dp),
                    highContrast = look.highContrast,
                )

                isRetroBevel && segStyle == SegStyle.FILL -> Modifier.retroBevelChrome(
                    look = look,
                    polarity = RetroBevelPolarity.SUNKEN,
                    doubleBevel = false,
                )

                isSkeuomorphBevel && segStyle == SegStyle.FILL -> Modifier.roundedTactileBevel(
                    cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                    raised = false,
                    drawRim = containerBorder == null,
                )

                else -> Modifier
            },
        )
        .then(
            if (drawBottomHairline && tokens.drawsBottomHairline && bottomHairlineColor != null) {
                Modifier.drawBehind {
                    val strokePx = tokens.bottomHairlineWidth.toPx()
                    drawRect(
                        color = bottomHairlineColor,
                        topLeft = Offset(0f, size.height - strokePx),
                        size = Size(size.width, strokePx),
                    )
                }
            } else {
                Modifier
            },
        )
        .then(if (containerTestTag != null) Modifier.testTag(containerTestTag) else Modifier)

    val applyContainerSurfaceTreatment = shouldApplySegmentedSubViewBarSurfaceTreatment(
        look = look,
        segStyle = segStyle,
        isPipBoy = isPipBoy,
        nestedInFrostedHost = nestedInFrostedHost,
    )

    ThemedSurface(
        modifier = containerModifier,
        role = ThemedSurfaceRole.BADGE,
        shape = containerShape,
        containerColor = containerColor,
        border = containerBorder,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = true,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        applySurfaceTreatment = applyContainerSurfaceTreatment,
        bevelRaised = false,
    ) {
        val animateFillSegmentMotion = segStyle == SegStyle.FILL &&
            !isPipBoy && !isRetroBevel && !isSkeuomorphBevel && !isMacAquaFill && look.navChrome != NavChrome.FRUTIGER_AERO
        val contentCs = MaterialTheme.colorScheme
        val innerPadding = when {
            isPipBoy -> 0.dp
            segStyle == SegStyle.FILL && compact -> (densityTokens.controlVerticalPadding / 2).coerceAtMost(4.dp)
            segStyle == SegStyle.FILL -> densityTokens.controlVerticalPadding / 2
            else -> 0.dp
        }
        val itemSpacing = when {
            isPipBoy -> 0.dp
            segStyle == SegStyle.FILL -> densityTokens.listSpacing / 2
            segStyle == SegStyle.PIVOT -> if (compact) densityTokens.listSpacing else densityTokens.controlHorizontalPadding
            else -> densityTokens.listSpacing
        }
        val adaptiveScroll = rememberShouldScrollCompactNavBar()
        val effectiveFontScale = currentEffectiveFontScale()
        val clampedAvailableWidthDp = LocalCompactNavBarAvailableWidth.current
        val availableWindowWidthDp = clampedAvailableWidthDp ?: rememberCompactNavBarAvailableWidthDp()
        val density = LocalDensity.current
        var measuredWidthPx by remember { mutableStateOf<Int?>(null) }
        val textMeasurer = rememberTextMeasurer()
        val currentLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
        val textStyle = when {
            isPipBoy -> MaterialTheme.typography.labelMedium
            isCompactMetroPivot -> MaterialTheme.typography.titleSmall
            segStyle == SegStyle.PIVOT && compact -> MaterialTheme.typography.titleMedium
            segStyle == SegStyle.PIVOT -> MaterialTheme.typography.headlineSmall
            else -> MaterialTheme.typography.labelMedium
        }
        val textLetterSpacing = if (isPipBoy) {
            0.8.sp
        } else {
            segmentedSubViewLetterSpacing(
                segStyle = segStyle,
                uppercaseLabels = look.uppercaseLabels,
                headerLetterSpacing = look.headerLetterSpacing,
                isCompactMetroPivot = isCompactMetroPivot,
            )
        }
        val horizontalItemPad = when {
            isPipBoy -> 10.dp
            segStyle == SegStyle.PIVOT -> densityTokens.listSpacing / 2
            else -> densityTokens.menuItemHorizontalPadding
        }
        val verticalItemPad = when {
            isPipBoy -> 10.dp
            isCompactMetroPivot -> (densityTokens.controlVerticalPadding / 2).coerceAtLeast(2.dp)
            compact -> densityTokens.controlVerticalPadding / 2
            else -> densityTokens.controlVerticalPadding
        }
        val measuredTextStyle = textStyle.copy(
            fontWeight = tokens.selectedFontWeight,
            letterSpacing = textLetterSpacing,
        )
        val badgeTextStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
        val subtitleBaseStyle = MaterialTheme.typography.labelSmall
        val subtitleTextStyle = subtitleBaseStyle.copy(
            fontFamily = look.monoFontFamily,
            fontSize = metadataFontSize(subtitleBaseStyle.fontSize),
            lineHeight = metadataLineHeight(subtitleBaseStyle.fontSize, subtitleBaseStyle.lineHeight),
        )
        val transformedLabels = options.map { option ->
            when {
                isPipBoy -> option.label.uppercase(currentLocale)
                segStyle == SegStyle.PIVOT -> option.label.lowercase(currentLocale)
                else -> if (look.uppercaseLabels) option.label.uppercase(currentLocale) else option.label
            }
        }
        val compactSpacing = densityTokens.compactSpacing
        val contentWidthBudgetDp = remember(
            options,
            transformedLabels,
            measuredTextStyle,
            subtitleTextStyle,
            badgeTextStyle,
            segStyle,
            isPipBoy,
            innerPadding,
            itemSpacing,
            horizontalItemPad,
            compactSpacing,
            density,
            textMeasurer,
        ) {
            val pipBoyPromptWidthDp = if (isPipBoy) {
                with(density) {
                    textMeasurer.measure(
                        text = "> ",
                        style = measuredTextStyle,
                        maxLines = 1,
                        softWrap = false,
                    ).size.width.toDp()
                }
            } else {
                0.dp
            }
            val specs = options.mapIndexed { idx, option ->
                val labelWidthDp = with(density) {
                    textMeasurer.measure(
                        text = transformedLabels[idx],
                        style = measuredTextStyle,
                        maxLines = 1,
                        softWrap = false,
                    ).size.width.toDp()
                }
                val subtitleWidthDp = option.subtitle?.let { subtitle ->
                    with(density) {
                        textMeasurer.measure(
                            text = subtitle,
                            style = subtitleTextStyle,
                            maxLines = 1,
                            softWrap = false,
                        ).size.width.toDp()
                    }
                } ?: 0.dp
                val textWidthDp = maxOf(labelWidthDp, subtitleWidthDp)
                val badgeLabel = formatBadgeCount(option.badgeCount)
                val badgeWidthDp = if (badgeLabel != null) {
                    val badgeTextWidthDp = with(density) {
                        textMeasurer.measure(
                            text = badgeLabel,
                            style = badgeTextStyle,
                            maxLines = 1,
                            softWrap = false,
                        ).size.width.toDp()
                    }
                    (badgeTextWidthDp + 10.dp).coerceAtLeast(18.dp)
                } else {
                    0.dp
                }
                val trailingLabelWidthDp = option.trailingLabel?.let { trailing ->
                    with(density) {
                        textMeasurer.measure(
                            text = trailing,
                            style = subtitleBaseStyle,
                            maxLines = 1,
                            softWrap = false,
                        ).size.width.toDp()
                    }
                } ?: 0.dp
                SegmentedOptionWidthSpec(
                    textWidthDp = textWidthDp,
                    hasIcon = option.icon != null,
                    hasLeadingIndicator = option.leadingIndicatorColor != null || option.leadingContent != null,
                    badgeWidthDp = badgeWidthDp,
                    trailingLabelWidthDp = trailingLabelWidthDp,
                    siblingActionWidthDp = if (option.siblingAction != null) 48.dp else 0.dp,
                )
            }
            computeSegmentedSelectorWidthBudgetDp(
                optionSpecs = specs,
                segStyle = segStyle,
                isPipBoy = isPipBoy,
                innerPadding = innerPadding,
                itemSpacing = itemSpacing,
                horizontalItemPad = horizontalItemPad,
                compactSpacing = compactSpacing,
                pipBoyPromptWidthDp = pipBoyPromptWidthDp,
            )
        }
        var measuredWidthDp by remember { mutableStateOf<Dp?>(null) }
        // Panel width, not window width: beside the nav rail a phone-width window leaves a
        // ~300dp panel, where equal-weight segments ellipsize labels ("ALL FRI...").
        // Scrolling keeps every label whole (Vince, 2.0.490 Friends panel).
        // Avoid BoxWithConstraints (SubcomposeLayout) so IntrinsicSize.Min parents (e.g. LCARS
        // PanelSpineContainer) can measure safely without throwing.
        val frostedTint = if (useHudScrim) contentCs.hudOverlaySurface(look) else inactiveContainer
        val widthModifier = if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier
        Column(modifier = widthModifier) {
            if (isPipBoy) {
                ThemedHorizontalDivider(
                    thickness = pipBoyRuleWidth,
                    color = tokens.pipBoyDividerColor,
                )
            }
            ThemedFrostedGlassHost(
                active = useFrostedGlass,
                cornerRadius = layout.cornerLarge,
                glassAlpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                borderColor = frostedOuterBorder,
                containerTint = frostedTint,
                tintOverride = frostedTint,
                modifier = widthModifier
                    .then(
                        if (useFrostedGlass) {
                            Modifier.clip(RoundedCornerShape(layout.cornerLarge))
                        } else {
                            Modifier
                        },
                    )
                    .onSizeChanged { size ->
                        measuredWidthPx = size.width
                        measuredWidthDp = with(density) { size.width.toDp() }
                    },
            ) {
                val isWideTrackedText = !isPipBoy &&
                    segStyle == SegStyle.TEXT &&
                    look.uppercaseLabels &&
                    look.headerLetterSpacing > 0.8f
                val effectivePanelWidthDp = measuredWidthDp
                    ?: clampedAvailableWidthDp?.let { (it - outerHorizontalPadding * 2).coerceAtLeast(0.dp) }
                val useScroll = !wrapContentRows && fillMaxWidth && (
                    adaptiveScroll ||
                        shouldScrollSegmentedSubViewBar(
                            entryCount = options.size,
                            explicitScrollable = scrollable,
                            segStyle = segStyle,
                            windowWidthDp = availableWindowWidthDp,
                            fontScale = effectiveFontScale,
                            panelWidthDp = effectivePanelWidthDp ?: SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP,
                            wideTrackedText = isWideTrackedText,
                            isPipBoy = isPipBoy,
                            contentWidthBudgetDp = if (effectivePanelWidthDp != null) contentWidthBudgetDp else null,
                        )
                    )
                val useFitOrScrollLayout = !wrapContentRows && useScroll && segStyle != SegStyle.PIVOT
                val scrollState = rememberScrollState()
                val scope = rememberCoroutineScope()
                val rowModifier = if (useScroll) {
                    widthModifier
                        .horizontalScroll(scrollState)
                        .selectableGroup()
                        .padding(innerPadding)
                } else {
                    widthModifier
                        .selectableGroup()
                        .padding(innerPadding)
                }.let { base ->
                    if (rowTestTag != null) base.testTag(rowTestTag) else base
                }

                val renderSegments: @Composable (RowScope?) -> Unit = { rowScope ->
                    options.forEachIndexed { index, option ->
                        val selected = option.value == selectedValue
                        val enabled = option.enabled
                        val bringIntoViewRequester = remember { BringIntoViewRequester() }
                        var isPlaced by remember { mutableStateOf(false) }
                        LaunchedEffect(selected, useScroll, isPlaced) {
                            if (useScroll && selected && isPlaced) {
                                try {
                                    bringIntoViewRequester.bringIntoView()
                                } catch (_: IllegalStateException) {
                                    // Outer scroll parent not yet placed in compact-height viewports.
                                }
                            }
                        }
                        val baseLabel = transformedLabels[index]
                        val stateTokens = rememberThemedControlStateTokens()
                        val macAquaTabGel = if (isMacAquaFill && selected) {
                            resolveMacAquaSegmentedTabGel(
                                containerColor = activeContainer,
                                contentColor = activeContent,
                                primary = contentCs.primary,
                                scrim = contentCs.scrim,
                                onSurface = contentCs.onSurface,
                                specularHighlight = lp.specularHighlight,
                                policy = MacAquaAccessibilityPolicy.from(
                                    highContrast = stateTokens.highContrast || look.highContrast,
                                    glassEnabled = glassEnabled,
                                    textFloor = if (stateTokens.highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else look.textFloor,
                                    chromeFloor = if (stateTokens.highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else look.chromeFloor,
                                ),
                                enabled = enabled,
                                surface = contentCs.surface,
                            )
                        } else {
                            null
                        }
                        val rawSegColors = rememberSegmentedFillColors(
                            animate = animateFillSegmentMotion,
                            selected = selected,
                            enabled = enabled,
                            activeContainer = activeContainer,
                            inactiveContainer = inactiveContainer,
                            activeContent = activeContent,
                            inactiveContent = inactiveContent,
                            frostedPillStyle = frostedPillStyle,
                            macAquaContentColor = macAquaTabGel?.contentColor,
                            stateTokens = stateTokens,
                        )
                        val isAeroFill = isAeroSegmentedFill(isPipBoy, segStyle, look, aeroMode)
                        val (segBg, segFg) = resolveAeroSegmentColors(
                            rawSegColors = rawSegColors,
                            isNestedAeroSelected = isAeroFill && selected && enabled && aeroMode == AeroControlSurfaceMode.NESTED_INSET,
                            look = look,
                            contentCs = contentCs,
                        )
                        val underlineColor = if (enabled) activeContent else stateTokens.chipDisabledSelectedBorderColor
                        val minTouchHeight = segmentedTabMinTouchHeight(
                            densityTokens.minTouchTarget,
                            minTouchTargetHeight,
                        )

                        val optionSiblingAction = option.siblingAction
                        val hasSiblingAction = optionSiblingAction != null
                        val itemBaseModifier = when {
                            !fillMaxWidth || hasSiblingAction || wrapContentRows -> Modifier.defaultMinSize(
                                minWidth = 48.dp,
                                minHeight = minTouchHeight,
                            )

                            useScroll ->
                                Modifier
                                    .defaultMinSize(minWidth = 64.dp, minHeight = minTouchHeight)
                                    .onGloballyPositioned { coords ->
                                        if (coords.size.width > 0 && coords.size.height > 0) {
                                            isPlaced = true
                                        }
                                    }
                                    .bringIntoViewRequester(bringIntoViewRequester)
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused && isPlaced) {
                                            scope.launch {
                                                try {
                                                    bringIntoViewRequester.bringIntoView()
                                                } catch (_: IllegalStateException) {
                                                    // Outer scroll parent not yet placed.
                                                }
                                            }
                                        }
                                    }

                            else ->
                                (rowScope?.run { Modifier.weight(1f) } ?: Modifier)
                                    .defaultMinSize(minHeight = minTouchHeight)
                        }

                        val activeUnderlineDp = tokens.activeUnderlineDp
                        val underlineModifier = when {
                            isPipBoy -> if (index < options.lastIndex) {
                                val pipBoyDividerColor = tokens.pipBoyDividerColor
                                Modifier.drawBehind {
                                    val drawnWidthPx = pipBoyRuleWidth.toPx()
                                        .coerceIn(0f, size.width.coerceAtLeast(0f))
                                    if (drawnWidthPx > 0f && size.height > 0f) {
                                        drawRect(
                                            color = pipBoyDividerColor,
                                            topLeft = Offset(
                                                x = resolvePipBoySegmentDividerLeftPx(
                                                    segmentWidthPx = size.width,
                                                    strokeWidthPx = drawnWidthPx,
                                                    layoutDirection = layoutDirection,
                                                ),
                                                y = 0f,
                                            ),
                                            size = Size(drawnWidthPx, size.height),
                                        )
                                    }
                                }
                            } else {
                                Modifier
                            }

                            selected && activeUnderlineDp != null -> Modifier.drawBehind {
                                val barPx = activeUnderlineDp.toPx()
                                drawRect(
                                    color = underlineColor,
                                    topLeft = Offset(0f, size.height - barPx),
                                    size = Size(size.width, barPx),
                                )
                            }

                            else -> Modifier
                        }

                        val textWeight = if (selected) tokens.selectedFontWeight else tokens.unselectedFontWeight

                        val segmentInteractionSource = remember { MutableInteractionSource() }
                        val isSegmentPressed = if (isRetroBevel || isSkeuomorphBevel) {
                            segmentInteractionSource.collectIsPressedAsState().value
                        } else {
                            false
                        }
                        val segmentBevelPolarity = resolveRetroBevelPolarity(
                            selectedOrChecked = selected,
                            pressed = isSegmentPressed,
                        )
                        val segmentFillModifier = when {
                            isPipBoy -> Modifier.background(segBg)

                            isFrostedMode -> resolveFrostedSegmentModifier(
                                selected = selected,
                                enabled = enabled,
                                frostedPillStyle = frostedPillStyle,
                                activeContainer = activeContainer,
                                frostedActiveBorder = frostedActiveBorder,
                                segShape = segShape,
                                stateTokens = stateTokens,
                            )

                            isFrostedFill -> Modifier.background(segBg.copy(alpha = 1f))

                            macAquaTabGel != null -> Modifier.macAquaGel(
                                base = macAquaTabGel.base,
                                highlight = macAquaTabGel.highlight,
                                cornerRadius = macAquaTabGel.cornerRadius,
                            )

                            isAeroFill -> resolveAeroSegmentFillModifier(
                                selected = selected,
                                enabled = enabled,
                                aeroMode = aeroMode,
                                segBg = segBg,
                                segShape = segShape,
                                look = look,
                                contentCs = contentCs,
                                specularHighlight = lp.specularHighlight,
                            )

                            else -> Modifier.background(segBg)
                        }
                        val optionContentDescription = option.contentDescription
                        val optionStateDescription = option.stateDescription
                        val renderSegmentBox: @Composable (Modifier) -> Unit = { boxModifier ->
                            Box(
                                modifier = boxModifier
                                    .semantics(mergeDescendants = true) {}
                                    .clip(segShape)
                                    .then(segmentFillModifier)
                                    .linkpointFocusRingIndicator(
                                        segmentInteractionSource,
                                        shape = segShape,
                                    )
                                    .retroBevelChrome(
                                        look = look,
                                        polarity = segmentBevelPolarity,
                                        doubleBevel = false,
                                    )
                                    .then(
                                        if (isSkeuomorphBevel && segStyle == SegStyle.FILL) {
                                            Modifier.roundedTactileBevel(
                                                cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                                                raised = !selected && !isSegmentPressed,
                                                drawRim = true,
                                                enabled = enabled,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .then(underlineModifier)
                                    .then(
                                        if (optionContentDescription != null || optionStateDescription != null) {
                                            Modifier.semantics {
                                                if (optionContentDescription != null) {
                                                    contentDescription = optionContentDescription
                                                }
                                                if (optionStateDescription != null) {
                                                    stateDescription = optionStateDescription
                                                }
                                            }
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .themedInteractiveState(
                                        interactionSource = segmentInteractionSource,
                                        enabled = enabled,
                                        shape = segShape,
                                        pointerIcon = PointerIcon.Hand,
                                        stateTokens = stateTokens,
                                        drawBorder = shouldDrawInteractiveBorderForTabStyle(
                                            segStyle = segStyle,
                                            isRetroBevel = isRetroBevel,
                                            isSkeuomorphBevel = isSkeuomorphBevel,
                                        ),
                                    )
                                    .audioSelectable(
                                        selected = selected,
                                        interactionSource = segmentInteractionSource,
                                        indication = LocalIndication.current,
                                        enabled = enabled,
                                        role = role,
                                        sound = sound,
                                        hapticEffect = hapticEffect,
                                        onClick = { onSelect(option.value) },
                                    )
                                    .padding(horizontal = horizontalItemPad, vertical = verticalItemPad)
                                    .then(if (option.testTag != null) Modifier.testTag(option.testTag) else Modifier),
                                contentAlignment = when {
                                    isPipBoy -> Alignment.Center
                                    isCompactMetroPivot -> Alignment.CenterStart
                                    segStyle == SegStyle.PIVOT -> Alignment.BottomStart
                                    else -> Alignment.Center
                                },
                            ) {
                                val segmentContentRow: @Composable () -> Unit = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                    ) {
                                        val leadingContent = option.leadingContent
                                        val indicatorColor = option.leadingIndicatorColor
                                        if (leadingContent != null) {
                                            leadingContent()
                                        } else if (indicatorColor != null) {
                                            Box(
                                                modifier = Modifier
                                                    .size(SEGMENTED_OPTION_INDICATOR_SIZE_DP)
                                                    .clip(look.hudStatusIndicatorShape)
                                                    .background(indicatorColor),
                                            )
                                        }
                                        val optionIcon = option.icon
                                        if (optionIcon != null && segStyle != SegStyle.PIVOT) {
                                            Icon(
                                                imageVector = optionIcon,
                                                contentDescription = null,
                                                tint = segFg,
                                                modifier = Modifier.size(SEGMENTED_OPTION_ICON_SIZE_DP),
                                            )
                                        }
                                        val optionSubtitle = option.subtitle
                                        if (optionSubtitle != null) {
                                            Column(
                                                horizontalAlignment = if (isCompactMetroPivot || segStyle == SegStyle.PIVOT) {
                                                    Alignment.Start
                                                } else {
                                                    Alignment.CenterHorizontally
                                                },
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (isPipBoy && selected) {
                                                        PipBoyTerminalPromptPrefix(
                                                            glyph = "> ",
                                                            style = textStyle,
                                                            fontWeight = textWeight,
                                                            letterSpacing = textLetterSpacing,
                                                            color = segFg,
                                                            testTagValue = option.testTag?.let { "${it}_pipboy_prompt" },
                                                        )
                                                    }
                                                    Text(
                                                        text = baseLabel,
                                                        style = textStyle,
                                                        fontWeight = textWeight,
                                                        letterSpacing = textLetterSpacing,
                                                        color = segFg,
                                                        maxLines = 1,
                                                        softWrap = !useScroll,
                                                        overflow = if (useScroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                                                    )
                                                }
                                                Text(
                                                    text = optionSubtitle,
                                                    style = subtitleTextStyle,
                                                    color = segFg,
                                                    maxLines = 1,
                                                    softWrap = !useScroll,
                                                    overflow = if (useScroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                                                )
                                            }
                                        } else {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (isPipBoy && selected) {
                                                    PipBoyTerminalPromptPrefix(
                                                        glyph = "> ",
                                                        style = textStyle,
                                                        fontWeight = textWeight,
                                                        letterSpacing = textLetterSpacing,
                                                        color = segFg,
                                                        testTagValue = option.testTag?.let { "${it}_pipboy_prompt" },
                                                    )
                                                }
                                                Text(
                                                    text = baseLabel,
                                                    style = textStyle,
                                                    fontWeight = textWeight,
                                                    letterSpacing = textLetterSpacing,
                                                    color = segFg,
                                                    maxLines = 1,
                                                    softWrap = !useScroll,
                                                    overflow = if (useScroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        val trailingLabel = option.trailingLabel
                                        if (trailingLabel != null) {
                                            Text(
                                                text = trailingLabel,
                                                style = subtitleBaseStyle,
                                                color = segFg,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = option.trailingLabelTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                                            )
                                        }
                                        if (option.badgeCount > 0) {
                                            LinkpointBadge(
                                                count = option.badgeCount,
                                                contentDescription = option.badgeContentDescription,
                                                tag = option.badgeTag,
                                            )
                                        }
                                    }
                                }
                                if (isStargateCommand) {
                                    val lockActiveColor = if (enabled) {
                                        tokens.stargateActiveLockBarColor
                                    } else {
                                        stateTokens.chipDisabledSelectedContentColor
                                    }
                                    val lockInactiveColor = if (enabled) {
                                        tokens.stargateInactiveLockBarColor
                                    } else {
                                        stateTokens.chipDisabledContentColor
                                    }
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(
                                            look.densityTokens.microSpacing,
                                            Alignment.CenterVertically,
                                        ),
                                    ) {
                                        StargateChevronLockBar(
                                            active = selected,
                                            activeColor = lockActiveColor,
                                            inactiveColor = lockInactiveColor,
                                            modifier = option.testTag?.let {
                                                Modifier.testTag("${it}_stargate_chevron_lock")
                                            } ?: Modifier,
                                        )
                                        segmentContentRow()
                                    }
                                } else {
                                    segmentContentRow()
                                }
                            }
                        }
                        CompositionLocalProvider(LocalFocusRingShape provides segShape) {
                            if (optionSiblingAction != null) {
                                val siblingContainerModifier = when {
                                    !fillMaxWidth || wrapContentRows -> Modifier

                                    useScroll ->
                                        Modifier
                                            .onGloballyPositioned { coords ->
                                                if (coords.size.width > 0 && coords.size.height > 0) {
                                                    isPlaced = true
                                                }
                                            }
                                            .bringIntoViewRequester(bringIntoViewRequester)
                                            .onFocusChanged { focusState ->
                                                if (focusState.isFocused && isPlaced) {
                                                    scope.launch {
                                                        try {
                                                            bringIntoViewRequester.bringIntoView()
                                                        } catch (_: IllegalStateException) {
                                                            // Outer scroll parent not yet placed.
                                                        }
                                                    }
                                                }
                                            }

                                    else -> rowScope?.run { Modifier.weight(1f) } ?: Modifier
                                }
                                Row(
                                    modifier = siblingContainerModifier,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    renderSegmentBox(
                                        if (!useScroll && fillMaxWidth && !wrapContentRows) {
                                            itemBaseModifier.weight(1f)
                                        } else {
                                            itemBaseModifier
                                        },
                                    )
                                    optionSiblingAction()
                                }
                            } else {
                                renderSegmentBox(itemBaseModifier)
                            }
                        }
                    }
                }
                val barContent: @Composable () -> Unit = {
                    if (wrapContentRows) {
                        FlowRow(
                            modifier = rowModifier,
                            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                            verticalArrangement = Arrangement.spacedBy(itemSpacing),
                        ) {
                            renderSegments(null)
                        }
                    } else if (useFitOrScrollLayout) {
                        val fitOrScrollMeasurePolicy = remember(itemSpacing, innerPadding, scrollable) {
                            createFitOrScrollSegmentedBarMeasurePolicy(
                                itemSpacing = itemSpacing,
                                innerPadding = innerPadding,
                                scrollable = scrollable,
                                measuredWidthPxProvider = { measuredWidthPx },
                            )
                        }
                        Layout(
                            content = { renderSegments(null) },
                            modifier = rowModifier,
                            measurePolicy = fitOrScrollMeasurePolicy,
                        )
                    } else {
                        Row(
                            modifier = rowModifier,
                            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            renderSegments(this)
                        }
                    }
                }
                if (useFrostedGlass) {
                    CompositionLocalProvider(LocalFrostedBackdropHost provides true) {
                        barContent()
                    }
                } else {
                    barContent()
                }
            }
        }
    }
}

private fun isAeroSegmentedFill(
    isPipBoy: Boolean,
    segStyle: SegStyle,
    look: ResolvedLook,
    aeroMode: AeroControlSurfaceMode,
): Boolean = !isPipBoy &&
    segStyle == SegStyle.FILL &&
    look.navChrome == NavChrome.FRUTIGER_AERO &&
    aeroMode != AeroControlSurfaceMode.NONE

private fun resolveAeroSegmentColors(
    rawSegColors: Pair<Color, Color>,
    isNestedAeroSelected: Boolean,
    look: ResolvedLook,
    contentCs: ColorScheme,
): Pair<Color, Color> {
    if (!isNestedAeroSelected) return rawSegColors
    val segBg = resolveAeroNestedInsetContainerColor(
        baseContainer = rawSegColors.first,
        hostSurface = look.cardSurface,
        fallbackSurface = contentCs.surface,
    )
    val segFg = resolveAeroNestedInsetForeground(
        containerColor = segBg,
        preferred = rawSegColors.second,
        alternate = contentCs.onPrimaryContainer,
        look = look,
    )
    return segBg to segFg
}

@Composable
private fun resolveFrostedSegmentModifier(
    selected: Boolean,
    enabled: Boolean,
    frostedPillStyle: FrostedSegmentedPillStyle?,
    activeContainer: Color,
    frostedActiveBorder: Color,
    segShape: Shape,
    stateTokens: ThemedControlStateTokens,
): Modifier {
    if (!selected) return Modifier
    val pillFill = if (enabled) {
        frostedPillStyle?.activeFill ?: activeContainer.copy(alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA)
    } else {
        stateTokens.chipDisabledSelectedContainerColor
    }
    val pillBorder = if (enabled) {
        frostedActiveBorder
    } else {
        stateTokens.chipDisabledSelectedBorderColor
    }
    return Modifier
        .background(pillFill, segShape)
        .themedBorder(width = 1.dp, color = pillBorder, shape = segShape)
}

@Composable
private fun resolveAeroSegmentFillModifier(
    selected: Boolean,
    enabled: Boolean,
    aeroMode: AeroControlSurfaceMode,
    segBg: Color,
    segShape: Shape,
    look: ResolvedLook,
    contentCs: ColorScheme,
    specularHighlight: Color,
): Modifier = when {
    !selected -> Modifier

    enabled && aeroMode == AeroControlSurfaceMode.STANDALONE_GLOSS ->
        Modifier.frutigerAeroGloss(cornerRadius = LocalLinkpointLayout.current.cornerSmall, tint = segBg)

    enabled && aeroMode == AeroControlSurfaceMode.NESTED_INSET -> {
        val rimColor = resolveAeroNestedInsetRimColor(
            preferredRim = contentCs.primary,
            insetContainer = segBg,
            hostSurface = look.cardSurface,
            look = look,
            specularHighlight = specularHighlight,
        )
        Modifier
            .background(segBg, segShape)
            .themedBorder(
                width = look.controlBorderWidth,
                color = rimColor,
                shape = segShape,
                enforceContrast = false,
            )
    }

    else -> Modifier.background(segBg, segShape)
}

private fun createFitOrScrollSegmentedBarMeasurePolicy(
    itemSpacing: Dp,
    innerPadding: Dp,
    scrollable: Boolean,
    measuredWidthPxProvider: () -> Int?,
): MeasurePolicy = MeasurePolicy { measurables, constraints ->
    if (measurables.isEmpty()) {
        return@MeasurePolicy layout(constraints.minWidth, constraints.minHeight) {}
    }
    val spacingPx = itemSpacing.roundToPx()
    val minSegmentWidthPx = 64.dp.roundToPx()
    val intrinsicWidthsPx = measurables.map { measurable ->
        measurable.maxIntrinsicWidth(constraints.maxHeight)
            .coerceAtLeast(minSegmentWidthPx)
    }
    // Explicitly scrollable bars keep intrinsic, density-scaled
    // segment widths: fill-distributing leftover width made
    // compact tabs wider than standard ones (smaller outer
    // padding/spacing left more to distribute), inverting
    // density monotonicity. Bars that only scroll because the
    // panel is narrow (scrollable=false) are fill bars, so
    // when their segments fit they fill the tray width;
    // computeSegmentedBarWidthsPx returns intrinsic widths
    // unchanged on overflow, preserving scroll behaviour.
    val availableInnerWidthPx = measuredWidthPxProvider()?.let { widthPx ->
        (widthPx - innerPadding.roundToPx() * 2).coerceAtLeast(0)
    }
    val targetWidthsPx = if (
        !scrollable && availableInnerWidthPx != null && availableInnerWidthPx > 0
    ) {
        computeSegmentedBarWidthsPx(
            intrinsicWidthsPx = intrinsicWidthsPx,
            availableWidthPx = availableInnerWidthPx,
            spacingPx = spacingPx,
        )
    } else {
        intrinsicWidthsPx
    }
    val childConstraintsBase = constraints.copy(minWidth = 0)
    val placeables = measurables.mapIndexed { index, measurable ->
        val targetWidth = targetWidthsPx[index]
        measurable.measure(
            childConstraintsBase.copy(
                minWidth = targetWidth,
                maxWidth = targetWidth,
            ),
        )
    }
    val totalWidth = (
        placeables.sumOf { it.width } +
            spacingPx * (placeables.size - 1).coerceAtLeast(0)
        ).coerceIn(constraints.minWidth, constraints.maxWidth)
    val maxHeight = placeables.maxOf { it.height }
        .coerceIn(constraints.minHeight, constraints.maxHeight)
    layout(totalWidth, maxHeight) {
        var x = 0
        placeables.forEach { placeable ->
            val y = Alignment.CenterVertically.align(placeable.height, maxHeight)
            placeable.placeRelative(x, y)
            x += placeable.width + spacingPx
        }
    }
}

@Composable
fun ThemedSegmentedSubViewBar(
    entries: List<SubViewEntry>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    hideOnLcars: Boolean = false,
    scrollable: Boolean = entries.size > 3,
    compact: Boolean = false,
    rowTestTag: String? = null,
    enabledProvider: (SubViewEntry) -> Boolean = { true },
    labelProvider: @Composable (SubViewEntry) -> String = { entry ->
        entry.labelRes?.let { stringResource(it) } ?: entry.label
    },
    badgeCountProvider: (SubViewEntry) -> Int = { 0 },
    badgeTagProvider: (SubViewEntry) -> String? = { null },
    testTagProvider: (SubViewEntry) -> String = { "subview_tab_${it.id}" },
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    if (entries.isEmpty()) return
    val isHostedByLcarsRail = LocalLcarsRailHostedSubViewKey.current != null
    if (hideOnLcars && isHostedByLcarsRail) return
    // labelProvider runs inside the frosted-host scope the selector will
    // render in, so labels composed there observe
    // LocalFrostedBackdropHost=true on frosted fill packs. The selector
    // itself is nested back under the caller's host value so it still
    // applies its own liquid-glass container instead of treating itself as
    // nested. Options and selector share this provider scope: snapshot
    // reads in enabledProvider/labelProvider (e.g. a caller-side `locked`
    // state) subscribe this scope, so the selector recomposes with fresh
    // options when they change (assigning a var inside a provider lambda
    // with the selector outside it left stale enabled state).
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val labelFrostedHost = inFrostedHost || (
        look.navChrome != NavChrome.PIP_BOY &&
            look.look.seg == SegStyle.FILL &&
            look.surfaceTreatment == SurfaceTreatment.FROSTED &&
            glassEnabled
        )
    CompositionLocalProvider(LocalFrostedBackdropHost provides labelFrostedHost) {
        val options = entries.map { entry ->
            ThemedSegmentedOption(
                value = entry.id,
                label = labelProvider(entry),
                enabled = enabledProvider(entry),
                testTag = testTagProvider(entry),
                badgeCount = badgeCountProvider(entry),
                badgeTag = badgeTagProvider(entry),
            )
        }
        CompositionLocalProvider(LocalFrostedBackdropHost provides inFrostedHost) {
            if (trailingContent == null) {
                ThemedSegmentedSelector(
                    options = options,
                    selectedValue = selectedId,
                    onSelect = onSelect,
                    modifier = modifier,
                    role = Role.Tab,
                    fillMaxWidth = true,
                    scrollable = scrollable,
                    compact = compact,
                    containerTestTag = "themed_segmented_subview_bar",
                    rowTestTag = rowTestTag,
                )
            } else {
                val drawsOuterBottomHairline =
                    look.navChrome != NavChrome.PIP_BOY && look.look.seg == SegStyle.TEXT
                val outerBottomHairlineColor = if (drawsOuterBottomHairline) {
                    look.headerDividerColor.copy(alpha = look.segmentedDividerAlpha)
                } else {
                    null
                }
                val outerBottomHairlineWidth = resolveSegmentedTextHairlineWidth(look)
                val outerHairlineHorizontalInset = if (compact) 0.dp else look.densityTokens.listSpacing
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .then(
                            if (outerBottomHairlineColor != null) {
                                Modifier.drawBehind {
                                    val strokePx = outerBottomHairlineWidth.toPx()
                                    val insetPx = outerHairlineHorizontalInset.toPx()
                                    val ruleWidth = (size.width - insetPx * 2f).coerceAtLeast(0f)
                                    drawRect(
                                        color = outerBottomHairlineColor,
                                        topLeft = Offset(insetPx, size.height - strokePx),
                                        size = Size(ruleWidth, strokePx),
                                    )
                                }
                            } else {
                                Modifier
                            },
                        )
                        .testTag("themed_segmented_subview_bar"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedSegmentedSelector(
                        options = options,
                        selectedValue = selectedId,
                        onSelect = onSelect,
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (drawsOuterBottomHairline) {
                                    Modifier.align(Alignment.Bottom)
                                } else {
                                    Modifier
                                },
                            ),
                        role = Role.Tab,
                        fillMaxWidth = true,
                        scrollable = scrollable,
                        compact = compact,
                        containerTestTag = null,
                        rowTestTag = rowTestTag,
                        drawBottomHairline = !drawsOuterBottomHairline,
                    )
                    Row(
                        modifier = Modifier
                            .padding(end = look.densityTokens.listSpacing)
                            .testTag("themed_segmented_subview_bar_trailing"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing / 2),
                        content = trailingContent,
                    )
                }
            }
        }
    }
}
