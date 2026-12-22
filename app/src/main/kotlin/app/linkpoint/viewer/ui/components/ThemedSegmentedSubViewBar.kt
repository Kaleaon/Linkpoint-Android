package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.rememberShouldScrollCompactNavBar
import app.linkpoint.viewer.ui.shouldScrollCompactNavBar
import kotlinx.coroutines.launch

internal val SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP: Dp = 360.dp

internal fun shouldScrollSegmentedSubViewBar(
    entryCount: Int,
    explicitScrollable: Boolean,
    segStyle: SegStyle,
    windowWidthDp: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
    panelWidthDp: Dp = windowWidthDp,
): Boolean = explicitScrollable ||
    entryCount > 3 ||
    segStyle == SegStyle.PIVOT ||
    panelWidthDp < SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP ||
    shouldScrollCompactNavBar(
        windowWidthDp = windowWidthDp,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    )

/**
 * Identifies the [app.linkpoint.viewer.ScreenSubViewRegistry] screen key whose sub-views are
 * currently rendered by the wide LCARS side rail (`shell_lcars_rail`), or `null` when no LCARS
 * side rail is actively hosting sub-views.
 */
val LocalLcarsRailHostedSubViewKey = compositionLocalOf<String?> { null }

/**
 * Unified segmented sub-view bar driven by [LocalLinkpointLook] and [SegStyle].
 * Renders filled pill/box segments for [SegStyle.FILL], transparent lowercase pivot headers
 * for [SegStyle.PIVOT], and transparent bottom-underlined tabs for [SegStyle.TEXT].
 *
 * Defaults to visible (`hideOnLcars = false`). When a caller opts into `hideOnLcars = true`,
 * the bar suppresses itself only while [LocalLcarsRailHostedSubViewKey] indicates that the wide
 * LCARS side rail is actively hosting sub-views.
 */
@Composable
fun ThemedSegmentedSubViewBar(
    entries: List<SubViewEntry>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    hideOnLcars: Boolean = false,
    scrollable: Boolean = entries.size > 3,
    labelProvider: @Composable (SubViewEntry) -> String = { it.label },
    badgeCountProvider: (SubViewEntry) -> Int = { 0 },
    badgeTagProvider: (SubViewEntry) -> String? = { null },
    testTagProvider: (SubViewEntry) -> String = { "subview_tab_${it.id}" },
) {
    if (entries.isEmpty()) return
    val isHostedByLcarsRail = LocalLcarsRailHostedSubViewKey.current != null
    if (hideOnLcars && isHostedByLcarsRail) return
    val look = LocalLinkpointLook.current

    val layout = LocalLinkpointLayout.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current

    val segStyle = look.look.seg
    val isFrostedFill = segStyle == SegStyle.FILL && look.surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedGlass = isFrostedFill && glassEnabled
    val segShape = look.segShape
    val activeContainer = look.segActiveContainer
    val activeContent = look.segActiveContent
    val inactiveContainer = look.segInactiveContainer
    val inactiveContent = look.segInactiveContent
    val dividerColor = look.headerDividerColor

    val frostedOuterBorder = ColorContrast.ensureMinContrast(
        fg = cs.outlineVariant,
        bg = inactiveContainer.copy(alpha = 1f),
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val frostedActiveBorder = ColorContrast.ensureMinContrast(
        fg = cs.primary,
        bg = activeContainer.copy(alpha = 1f),
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val containerColor = when {
        useFrostedGlass -> Color.Transparent
        isFrostedFill -> inactiveContainer.copy(alpha = 1f)
        segStyle == SegStyle.FILL -> inactiveContainer
        else -> Color.Transparent
    }
    val containerBorder = when {
        useFrostedGlass -> null
        segStyle == SegStyle.FILL -> look.cardBorder ?: BorderStroke(look.controlBorderWidth, dividerColor)
        else -> null
    }
    val containerShape = when (segStyle) {
        SegStyle.FILL -> segShape
        SegStyle.PIVOT, SegStyle.TEXT -> RectangleShape
    }
    val densityTokens = look.densityTokens
    val outerHorizontalPadding = when (segStyle) {
        SegStyle.FILL -> densityTokens.listSpacing
        SegStyle.PIVOT -> densityTokens.menuItemHorizontalPadding
        SegStyle.TEXT -> densityTokens.listSpacing
    }
    val outerVerticalPadding = when (segStyle) {
        SegStyle.FILL -> densityTokens.controlVerticalPadding / 2
        SegStyle.PIVOT -> densityTokens.controlVerticalPadding / 3
        SegStyle.TEXT -> 0.dp
    }
    val containerModifier = modifier
        .fillMaxWidth()
        .padding(horizontal = outerHorizontalPadding, vertical = outerVerticalPadding)
        .then(
            if (segStyle == SegStyle.TEXT) {
                Modifier.drawBehind {
                    val strokePx = 1.dp.toPx()
                    drawRect(
                        color = dividerColor.copy(alpha = 0.45f),
                        topLeft = Offset(0f, size.height - strokePx),
                        size = Size(size.width, strokePx),
                    )
                }
            } else {
                Modifier
            },
        )
        .testTag("themed_segmented_subview_bar")

    Surface(
        modifier = containerModifier,
        shape = containerShape,
        color = containerColor,
        border = containerBorder,
    ) {
        val innerPadding = if (segStyle == SegStyle.FILL) densityTokens.controlVerticalPadding / 2 else 0.dp
        val itemSpacing = when (segStyle) {
            SegStyle.FILL -> densityTokens.listSpacing / 2
            SegStyle.PIVOT -> densityTokens.controlHorizontalPadding
            SegStyle.TEXT -> densityTokens.listSpacing
        }
        val adaptiveScroll = rememberShouldScrollCompactNavBar()
        val density = LocalDensity.current
        var measuredWidthDp by remember { mutableStateOf<Dp?>(null) }
        // Panel width, not window width: beside the nav rail a phone-width window leaves a
        // ~300dp panel, where equal-weight segments ellipsize labels ("ALL FRI...").
        // Scrolling keeps every label whole (Vince, 2.0.490 Friends panel).
        // Avoid BoxWithConstraints (SubcomposeLayout) so IntrinsicSize.Min parents (e.g. LCARS
        // PanelSpineContainer) can measure safely without throwing.
        val frostedContainerModifier = if (useFrostedGlass) {
            Modifier.liquidGlassSurface(
                tint = inactiveContainer.copy(alpha = 0.72f),
                accent = cs.primary,
                highlight = lp.specularHighlight,
                cornerRadius = layout.cornerLarge,
                isLight = lp.isLight,
                refractionStrength = 0.85f,
                glassEnabled = true,
                borderColor = frostedOuterBorder,
            )
        } else {
            Modifier
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(frostedContainerModifier)
                .onSizeChanged { size ->
                    measuredWidthDp = with(density) { size.width.toDp() }
                },
        ) {
            val useScroll = scrollable ||
                segStyle == SegStyle.PIVOT ||
                adaptiveScroll ||
                (measuredWidthDp?.let { it < SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP } ?: false)
            val scrollState = rememberScrollState()
            val scope = rememberCoroutineScope()
            val rowModifier = if (useScroll) {
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .selectableGroup()
                    .padding(innerPadding)
            } else {
                Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .padding(innerPadding)
            }

            Row(
                modifier = rowModifier,
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                entries.forEach { entry ->
                    val selected = entry.id == selectedId
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    LaunchedEffect(selected, useScroll) {
                        if (useScroll && selected) {
                            bringIntoViewRequester.bringIntoView()
                        }
                    }
                    val rawLabel = labelProvider(entry)
                    val displayLabel = when (segStyle) {
                        SegStyle.PIVOT -> rawLabel.lowercase()

                        SegStyle.FILL, SegStyle.TEXT ->
                            if (look.uppercaseLabels) rawLabel.uppercase() else rawLabel
                    }
                    val segBg = if (selected) activeContainer else inactiveContainer
                    val segFg = if (selected) activeContent else inactiveContent

                    val itemBaseModifier = if (useScroll) {
                        Modifier
                            .defaultMinSize(minWidth = 64.dp, minHeight = densityTokens.minTouchTarget)
                            .bringIntoViewRequester(bringIntoViewRequester)
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused) {
                                    scope.launch { bringIntoViewRequester.bringIntoView() }
                                }
                            }
                    } else {
                        Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                    }

                    val underlineModifier = when (segStyle) {
                        SegStyle.FILL -> Modifier

                        SegStyle.PIVOT -> if (selected) {
                            Modifier.drawBehind {
                                val barPx = 3.dp.toPx()
                                drawRect(
                                    color = activeContent,
                                    topLeft = Offset(0f, size.height - barPx),
                                    size = Size(size.width, barPx),
                                )
                            }
                        } else {
                            Modifier
                        }

                        SegStyle.TEXT -> if (selected) {
                            Modifier.drawBehind {
                                val barPx = 2.dp.toPx()
                                drawRect(
                                    color = activeContent,
                                    topLeft = Offset(0f, size.height - barPx),
                                    size = Size(size.width, barPx),
                                )
                            }
                        } else {
                            Modifier
                        }
                    }

                    val textStyle = when (segStyle) {
                        SegStyle.PIVOT -> MaterialTheme.typography.headlineSmall
                        SegStyle.FILL, SegStyle.TEXT -> MaterialTheme.typography.labelMedium
                    }
                    val textWeight = when (segStyle) {
                        SegStyle.PIVOT -> if (selected) FontWeight.Normal else FontWeight.Light
                        SegStyle.FILL, SegStyle.TEXT -> if (selected) FontWeight.Bold else FontWeight.Medium
                    }
                    val textLetterSpacing = when (segStyle) {
                        SegStyle.PIVOT -> (-0.25).sp
                        SegStyle.FILL, SegStyle.TEXT -> if (look.uppercaseLabels) 0.8.sp else 0.sp
                    }
                    val horizontalItemPad = when (segStyle) {
                        SegStyle.PIVOT -> densityTokens.listSpacing / 2
                        SegStyle.FILL, SegStyle.TEXT -> densityTokens.menuItemHorizontalPadding
                    }
                    val verticalItemPad = densityTokens.controlVerticalPadding

                    val badgeCount = badgeCountProvider(entry)
                    val badgeTag = badgeTagProvider(entry)
                    val segBgModifier = when {
                        useFrostedGlass && selected -> Modifier.liquidGlassSurface(
                            tint = activeContainer.copy(alpha = 0.78f),
                            accent = cs.primary,
                            highlight = lp.specularHighlight,
                            cornerRadius = layout.cornerLarge,
                            isLight = lp.isLight,
                            refractionStrength = 0.85f,
                            glassEnabled = true,
                            borderColor = frostedActiveBorder,
                        )

                        useFrostedGlass -> Modifier

                        isFrostedFill -> Modifier.background(segBg.copy(alpha = 1f))

                        else -> Modifier.background(segBg)
                    }
                    CompositionLocalProvider(LocalFocusRingShape provides segShape) {
                        Box(
                            modifier = itemBaseModifier
                                .clip(segShape)
                                .then(segBgModifier)
                                .then(underlineModifier)
                                .audioSelectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    sound = UiInteractionSound.TAB_SWITCH,
                                    onClick = { onSelect(entry.id) },
                                )
                                .padding(horizontal = horizontalItemPad, vertical = verticalItemPad)
                                .testTag(testTagProvider(entry)),
                            contentAlignment = if (segStyle == SegStyle.PIVOT) Alignment.BottomStart else Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = displayLabel,
                                    style = textStyle,
                                    fontWeight = textWeight,
                                    letterSpacing = textLetterSpacing,
                                    color = segFg,
                                    maxLines = 1,
                                    softWrap = !useScroll,
                                    overflow = if (useScroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                                if (badgeCount > 0) {
                                    LinkpointBadge(count = badgeCount, tag = badgeTag)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
