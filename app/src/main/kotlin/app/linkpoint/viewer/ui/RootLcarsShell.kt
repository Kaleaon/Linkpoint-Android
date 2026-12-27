package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LcarsCodeBadge
import app.linkpoint.viewer.ui.components.LcarsDecorativeText
import app.linkpoint.viewer.ui.components.LcarsElbowHeader
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberLcarsWorldBadgeReservedWidth
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.themedBorder
import java.util.Locale

internal val LCARS_RAIL_MERGED_BADGE_HEIGHT: Dp = 20.dp
internal val LCARS_WORLD_BOTTOM_BAR_VERTICAL_PADDING: Dp = 2.dp

internal data class LcarsWorldChromePolicy(
    val mergeHeaderIntoRail: Boolean,
    val collapseTopBarIntoBottomBar: Boolean,
) {
    val omitTopBar: Boolean
        get() = mergeHeaderIntoRail || collapseTopBarIntoBottomBar
}

/**
 * Resolves World-mode chrome adaptation for [LcarsSplitFrameShell] so all standard phone,
 * foldable, tablet, and Large Type viewports stay at or above
 * [LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION] (`0.85f`):
 * - In World mode, projects the unobstructed 3D viewport area fraction with the top bar retained
 *   from live container width/height, resolved rail width, rail gap, frame horizontal padding,
 *   and top/bottom bar heights.
 * - When projected unobstructed area falls below [LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION] and
 *   [ShellCompactHeightPolicy.useStartRail] is true, merges the top header badge and actions
 *   trigger into the start rail and omits the top bar.
 * - When projected unobstructed area falls below [LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION],
 *   [ShellCompactHeightPolicy.useStartRail] is false (including tabletop foldables where the
 *   start rail is suppressed), and [bottomBarAvailable] is true, collapses the top header into
 *   `shell_lcars_bar`'s `48.dp` overflow trigger and omits the top bar.
 * - When the IME hides the bottom bar ([bottomBarAvailable] is false), keeps the top header
 *   visible so global actions remain reachable.
 * - Non-World destinations keep their full LCARS header unless compact-height start-rail policy
 *   already merges the header into the rail.
 */
internal fun resolveLcarsWorldChromePolicy(
    isWorldMode: Boolean,
    compactPolicy: ShellCompactHeightPolicy,
    lcarsViewportWidth: Dp,
    lcarsViewportHeight: Dp,
    railWidth: Dp = 76.dp,
    railGap: Dp = 4.dp,
    frameHorizontalPadding: Dp = 2.dp,
    topBarHeight: Dp = if (compactPolicy.isCompactHeight) 48.dp else 50.dp,
    bottomBarHeight: Dp = 52.dp,
    bottomBarAvailable: Boolean = !compactPolicy.hideBottomBar,
): LcarsWorldChromePolicy {
    val totalArea = lcarsViewportWidth.value * lcarsViewportHeight.value
    val exceedsChromeBudget = if (totalArea > 0f) {
        val horizontalChrome = (frameHorizontalPadding * 2) + if (compactPolicy.useStartRail) {
            railWidth + railGap
        } else {
            0.dp
        }
        val verticalChrome = topBarHeight + if (!compactPolicy.useStartRail && bottomBarAvailable) {
            bottomBarHeight
        } else {
            0.dp
        }
        val projectedViewportWidth = (lcarsViewportWidth.value - horizontalChrome.value).coerceAtLeast(0f)
        val projectedViewportHeight = (lcarsViewportHeight.value - verticalChrome.value).coerceAtLeast(0f)
        val projectedFraction = (projectedViewportWidth * projectedViewportHeight) / totalArea
        projectedFraction < LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION
    } else {
        compactPolicy.isCompactHeight
    }
    val mergeHeaderIntoRail = compactPolicy.useStartRail &&
        (compactPolicy.isCompactHeight || (isWorldMode && exceedsChromeBudget))
    val collapseTopBarIntoBottomBar = isWorldMode && !compactPolicy.useStartRail &&
        bottomBarAvailable && (compactPolicy.isCompactHeight || exceedsChromeBudget)
    return LcarsWorldChromePolicy(
        mergeHeaderIntoRail = mergeHeaderIntoRail,
        collapseTopBarIntoBottomBar = collapseTopBarIntoBottomBar,
    )
}

internal fun resolveLcarsEffectiveNavBarWidth(
    viewportWidth: Dp,
    collapseTopBarIntoBottomBar: Boolean,
    barHorizontalPadding: Dp,
    overflowTriggerWidth: Dp = 48.dp,
): Dp = if (collapseTopBarIntoBottomBar) {
    (viewportWidth - overflowTriggerWidth - barHorizontalPadding).coerceAtLeast(0.dp)
} else {
    viewportWidth
}

internal fun resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail: Boolean): Dp = if (mergeHeaderIntoRail) {
    LCARS_RAIL_MERGED_BADGE_HEIGHT + SHELL_COMPACT_RAIL_HEADER_STACK_GAP + SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT
} else {
    0.dp
}

internal const val LCARS_RAIL_TWO_ROW_MIN_HEIGHT_DP = 44f
internal const val LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_DP = 16f
private const val LCARS_RAIL_TWO_ROW_MIN_VERTICAL_PADDING_DP = 4f
internal val LCARS_SLIM_RAIL_MAX_WIDTH: Dp = 88.dp

/**
 * Returns `true` when an LCARS rail item should collapse from its two-row stacked layout
 * (`01-CHT` code + icon above the uppercase label) into a single-row compact [Row].
 *
 * Standard tablet and wide-rail heights (`48.dp..58.dp`, including Pass 1 compression at `768.dp`
 * viewport height) stay two-row so numeric codes remain visible; collapse triggers when
 * [itemHeight] drops below `44.dp` or when high [fontScale] / expanded [baseLineHeightSp]
 * (such as in-app Large Type `22.sp` `labelSmall` line height) prevents two rows from fitting
 * cleanly without vertical clipping.
 */
internal fun shouldUseCompactSingleRowLcarsRailItem(
    itemHeight: Dp,
    fontScale: Float = 1f,
    baseLineHeightSp: Float = LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_DP,
): Boolean {
    val safeFontScale = fontScale.coerceAtLeast(1f)
    val safeBaseLineHeight = baseLineHeightSp.takeIf { it.isFinite() && it > 0f }
        ?: LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_DP
    val minTwoRowHeight = maxOf(
        LCARS_RAIL_TWO_ROW_MIN_HEIGHT_DP,
        (safeBaseLineHeight * 2f * safeFontScale) + LCARS_RAIL_TWO_ROW_MIN_VERTICAL_PADDING_DP,
    ).dp
    return itemHeight < minTwoRowHeight
}

internal fun lcarsCodeFor(destination: NavDestination): String = LCARS_DESTINATION_CODES.getValue(destination)

/**
 * 3. LCARS: authentic split-frame elbow geometry on a pure-black void
 * (docs/NEW-VERSION-DESIGN.md §7 — never recoloured cards).
 */
@Composable
internal fun LcarsSplitFrameShell(
    state: ShellChromeState,
    host: ViewerHost,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = state.layout
    val look = state.look
    val lcars = look.lcars
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(layout.borderWidth, fallback = 0.dp)
    val chromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
    val imeVisible = rememberImeVisible()
    val isWorldMode = state.selectedDestination == NavDestination.WORLD
    val fallbackWindowWidth = rememberWindowWidthDp()
    val fallbackWindowHeight = rememberWindowHeightDp()
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val containerWidth = if (maxWidth != Dp.Infinity && maxWidth > 0.dp) maxWidth else fallbackWindowWidth
        val containerHeight = if (maxHeight != Dp.Infinity && maxHeight > 0.dp) maxHeight else fallbackWindowHeight
        val lcarsViewportWidth = state.viewportWidthDp?.takeIf { it > 0.dp } ?: containerWidth
        val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(viewportWidthDp = lcarsViewportWidth)
        val frameHorizontalPadding = if (isWorldMode) {
            lcars.worldHeaderHorizontalPadding
        } else {
            lcars.headerHorizontalPadding
        }
        val spineWidth = rememberAdaptiveRailWidth(
            resolvePackRailBaseWidthForViewport(
                packGeometry = packGeometry,
                viewportWidthDp = lcarsViewportWidth,
                preferSlimWorldRail = isWorldMode,
            ),
            maxWidth = if (isWorldMode) {
                resolveLcarsWorldMaxRailWidth(
                    lcarsViewportWidth = lcarsViewportWidth,
                    railGap = panelGap,
                    frameHorizontalPadding = frameHorizontalPadding,
                )
            } else {
                SHELL_ADAPTIVE_RAIL_MAX_WIDTH
            },
        )
        val navShape = look.navIndicatorShape
        val spacingUnit = layout.spacingUnit
        val listSpacing = look.listSpacing
        val lcarsColors = remember(cs, look.highContrast) {
            resolveLcarsChromeColors(cs, highContrast = look.highContrast)
        }
        val compactPolicy = rememberShellCompactHeightPolicy(state)
        val useWideLcarsFrame = state.isWide && compactPolicy.useStartRail
        val showCompactBottomBar = !compactPolicy.hideBottomBar && !imeVisible
        val effectiveFontScale = currentEffectiveFontScale()
        val titleSmallLineHeightSp = MaterialTheme.typography.titleSmall.lineHeight
            .takeIf { it.isSp }
            ?.value
            ?: LCARS_WORLD_TOP_BAR_DEFAULT_LINE_HEIGHT_SP
        val labelSmallLineHeightSp = MaterialTheme.typography.labelSmall.lineHeight
            .takeIf { it.isSp }
            ?.value
            ?: LCARS_WORLD_BOTTOM_BAR_DEFAULT_LINE_HEIGHT_SP
        val worldTopBarHeight = resolveLcarsWorldTopBarHeight(
            toolbarHeight = packGeometry.toolbarHeightDp.dp,
            panelGap = panelGap,
            isCompactHeight = compactPolicy.isCompactHeight,
            effectiveFontScale = effectiveFontScale,
            titleSmallLineHeightSp = titleSmallLineHeightSp,
        )
        val worldBottomBarHeight = resolveLcarsWorldBottomBarHeight(
            dockBarHeight = dockBarHeight,
            tabVerticalPadding = LocalLinkpointDensity.current.microSpacing,
            effectiveFontScale = effectiveFontScale,
            labelSmallLineHeightSp = labelSmallLineHeightSp,
            activeIndicatorHeight = lcars.activeTabIndicatorHeight,
        )
        val worldChromePolicy = resolveLcarsWorldChromePolicy(
            isWorldMode = isWorldMode,
            compactPolicy = compactPolicy,
            lcarsViewportWidth = lcarsViewportWidth,
            lcarsViewportHeight = containerHeight,
            railWidth = spineWidth,
            railGap = panelGap,
            frameHorizontalPadding = frameHorizontalPadding,
            topBarHeight = worldTopBarHeight,
            bottomBarHeight = worldBottomBarHeight,
            bottomBarAvailable = showCompactBottomBar,
        )
        val mergeHeaderIntoRail = worldChromePolicy.mergeHeaderIntoRail
        val omitTopBar = worldChromePolicy.omitTopBar
        CompositionLocalProvider(LocalShellCompactHeightPolicy provides compactPolicy) {
            Scaffold(
                containerColor = cs.background,
                snackbarHost = {
                    LinkpointSnackbarHost(
                        hostState = state.snack,
                        windowInsets = if (showCompactBottomBar) {
                            safeSnackbarInsets().only(WindowInsetsSides.Horizontal)
                        } else {
                            safeSnackbarInsets()
                        },
                    )
                },
                bottomBar = {
                    if (showCompactBottomBar) {
                        val lcarsBottomSurface: @Composable () -> Unit = {
                            ThemedSurface(
                                role = ThemedSurfaceRole.PANEL,
                                shape = RectangleShape,
                                containerColor = cs.surface,
                                border = if (chromeRuleWidth > 0.dp) chromeBorder else null,
                                useDefaultBorder = false,
                                tonalElevation = chromeElevation,
                                shadowElevation = chromeElevation,
                                modifier =
                                Modifier
                                    .then(
                                        if (bookLeadingPaneWidthDp != null) {
                                            Modifier.widthIn(max = bookLeadingPaneWidthDp)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .fillMaxWidth()
                                    .then(
                                        if (bookLeadingPaneWidthDp != null) {
                                            Modifier.safeBookLeadingBottomBarPadding()
                                        } else {
                                            Modifier.safeBottomBarPadding()
                                        },
                                    )
                                    .heightIn(min = dockBarHeight)
                                    .testTag("shell_lcars_bar"),
                            ) {
                                val barHorizontalPadding = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp)
                                val interTabSpacing = (listSpacing * 0.5f).coerceIn(2.dp, 6.dp)
                                val lcarsTabHorizontalPadding = LocalLinkpointDensity.current.microSpacing
                                val lcarsTabLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                val horizontalInsetWidthDp = rememberSafeAreaChromeHorizontalInsetWidthDp(
                                    bookLeadingPaneOnly = bookLeadingPaneWidthDp != null,
                                )
                                val insetAdjustedWidthDp =
                                    ((bookLeadingPaneWidthDp ?: lcarsViewportWidth) - horizontalInsetWidthDp).coerceAtLeast(0.dp)
                                val effectiveNavBarWidth = resolveLcarsEffectiveNavBarWidth(
                                    viewportWidth = insetAdjustedWidthDp,
                                    collapseTopBarIntoBottomBar = worldChromePolicy.collapseTopBarIntoBottomBar,
                                    barHorizontalPadding = barHorizontalPadding,
                                )
                                val lcarsNeedsOverflowScroll = rememberCompactNavBarNeedsOverflowScroll(
                                    items = state.navLayout.compactItems,
                                    labelStyle = lcarsTabLabelStyle,
                                    casing = ShellTabLabelCasing.UPPERCASE,
                                    barHorizontalPadding = barHorizontalPadding,
                                    interTabSpacing = interTabSpacing,
                                    tabHorizontalPadding = lcarsTabHorizontalPadding,
                                    availableWidthDp = effectiveNavBarWidth,
                                )
                                val barContent: @Composable (Modifier) -> Unit = { navBarModifier ->
                                    AdaptiveCompactNavBar(
                                        items = state.navLayout.compactItems,
                                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                        modifier = navBarModifier,
                                        // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                                        contentPadding = PaddingValues(
                                            horizontal = barHorizontalPadding,
                                            vertical = if (isWorldMode) LCARS_WORLD_BOTTOM_BAR_VERTICAL_PADDING else (spacingUnit * 0.45f).coerceIn(4.dp, 6.dp),
                                        ),
                                        horizontalArrangement = Arrangement.spacedBy(interTabSpacing),
                                        scrollHorizontalArrangement = Arrangement.spacedBy(interTabSpacing),
                                        verticalAlignment = Alignment.CenterVertically,
                                        forceScroll = lcarsNeedsOverflowScroll,
                                        availableWidthDp = effectiveNavBarWidth,
                                    ) { dest, itemModifier, isScrollable ->
                                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                        val badgeCount = state.badgeCount(dest)
                                        val blockIndex = state.navLayout.compactItems.indexOf(dest).coerceAtLeast(0)
                                        val blockColors = lcarsColors.primaryBlockFor(blockIndex, active)
                                        val pillBg = blockColors.background
                                        val preferredPillFg = blockColors.foreground
                                        val pillFg =
                                            ColorContrast.bestOnColor(
                                                container = pillBg,
                                                preferred = preferredPillFg,
                                                alternate = cs.scrim,
                                                minRatio = look.textFloor,
                                            )
                                        Column(
                                            modifier =
                                            itemModifier
                                                .minimumInteractiveComponentSize()
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .clip(navShape)
                                                .background(pillBg)
                                                .then(
                                                    lcarsActivePrimaryBorderModifier(
                                                        look = look,
                                                        blockColors = blockColors,
                                                        active = active,
                                                        shape = navShape,
                                                    ),
                                                )
                                                .shellTabSelectable(
                                                    selected = active,
                                                    shape = navShape,
                                                    onClick = { state.onSelectDestination(dest) },
                                                ).padding(vertical = LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.screenPadding else LocalLinkpointDensity.current.microSpacing)
                                                .testTag("nav_tab_${dest.testTagKey}"),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            if (active) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(24.dp)
                                                        .height(lcars.activeTabIndicatorHeight)
                                                        .clip(look.badgeShape)
                                                        .background(pillFg)
                                                        .testTag("lcars_nav_${dest.testTagKey}_active_indicator"),
                                                )
                                            }
                                            ShellBadgedTabIcon(
                                                destination = dest,
                                                badgeCount = badgeCount,
                                                tint = pillFg,
                                                iconSize = 18.dp,
                                                active = active,
                                            )
                                            Text(
                                                text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                color = pillFg,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                if (worldChromePolicy.collapseTopBarIntoBottomBar) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        barContent(Modifier.weight(1f))
                                        ShellCompactHeaderOverflowMenu(
                                            state = state,
                                            modifier = Modifier.padding(end = barHorizontalPadding),
                                            triggerTestTag = "shell_lcars_bar_header_actions_button",
                                            menuTestTag = "shell_lcars_bar_header_actions_menu",
                                            iconTint = cs.onSurface,
                                            triggerMinSize = 48.dp,
                                        )
                                    }
                                } else {
                                    barContent(Modifier)
                                }
                            }
                        }
                        if (bookLeadingPaneWidthDp != null) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.BottomStart,
                            ) {
                                lcarsBottomSurface()
                            }
                        } else {
                            lcarsBottomSurface()
                        }
                    }
                },
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
            ) { pad ->
                val lcarsInsets = safeAreaChromeInsets()
                val lcarsDensity = LocalDensity.current
                val lcarsLayoutDirection = LocalLayoutDirection.current
                val lcarsBottomInsetDp = with(lcarsDensity) { lcarsInsets.getBottom(lcarsDensity).toDp() }
                val lcarsStartInsetDp = with(lcarsDensity) {
                    when (lcarsLayoutDirection) {
                        LayoutDirection.Ltr -> lcarsInsets.getLeft(lcarsDensity, lcarsLayoutDirection)
                        LayoutDirection.Rtl -> lcarsInsets.getRight(lcarsDensity, lcarsLayoutDirection)
                    }.toDp()
                }
                val lcarsBottomChromeHeightDp = rememberPreImeBottomChromeHeightDp(
                    measuredBottomPaddingDp = maxOf(pad.calculateBottomPadding(), lcarsBottomInsetDp),
                    imeVisible = imeVisible,
                    state.layout.key,
                    state.packGeometry,
                    compactPolicy,
                    isWorldMode,
                    lcarsDensity,
                )
                Column(
                    modifier =
                    Modifier
                        .padding(pad)
                        .consumeWindowInsets(pad)
                        .fillMaxSize()
                        .background(cs.background)
                        .windowInsetsPadding(lcarsInsets)
                        .consumeWindowInsets(lcarsInsets)
                        .testTag("shell_lcars_frame"),
                ) {
                    if (!omitTopBar) {
                        val bookTopHeaderMaxWidthDp = if (bookLeadingPaneWidthDp != null) {
                            (bookLeadingPaneWidthDp - lcarsStartInsetDp).coerceAtLeast(0.dp)
                        } else {
                            null
                        }
                        val bookTopHeaderClampedWidthDp = if (bookTopHeaderMaxWidthDp != null) {
                            (lcarsViewportWidth - bookTopHeaderMaxWidthDp).coerceAtLeast(0.dp)
                        } else {
                            0.dp
                        }
                        val lcarsTopBarFrame: @Composable () -> Unit = {
                            ShellTopBarFrame(
                                host = state.host,
                                modifier = Modifier
                                    .then(
                                        if (bookTopHeaderMaxWidthDp != null) {
                                            Modifier.widthIn(max = bookTopHeaderMaxWidthDp)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .testTag("shell_lcars_top_bar_frame"),
                                applyStatusBarsPadding = false,
                            ) {
                                if (compactPolicy.collapseHeaderToSingleLine) {
                                    ShellHeaderRow(
                                        state = state,
                                        modifier = Modifier.padding(horizontal = frameHorizontalPadding),
                                        titleText = state.title.uppercase(),
                                        subtitleText = "",
                                        titleStyle = MaterialTheme.typography.titleSmall,
                                        titleColor = cs.primary,
                                        titleFontWeight = FontWeight.Bold,
                                        titleLetterSpacing = lcars.headerTitleLetterSpacing,
                                        subtitleColor = cs.secondary,
                                        trailingActions = {
                                            HeaderActionIcons(
                                                state = state,
                                                reservedLeadingWidthDp = bookTopHeaderClampedWidthDp,
                                            )
                                        },
                                    )
                                } else if (useWideLcarsFrame) {
                                    // Top LCARS authentic swept concave-inner-radius elbow bar
                                    val wideElbowInnerRadius = if (isWorldMode) lcars.worldElbowInnerRadius else lcars.elbowInnerRadius
                                    LcarsElbowHeader(
                                        spineWidth = spineWidth,
                                        barHeight = if (isWorldMode) lcars.worldSweepBarHeight else lcars.sweepBarHeight,
                                        outerRadius = if (isWorldMode) lcars.worldElbowOuterRadius else lcars.elbowOuterRadius,
                                        innerRadius = wideElbowInnerRadius,
                                        gap = panelGap,
                                        elbowOverhang = if (isWorldMode) 0.dp else lcars.elbowOverhang,
                                        minHeight = if (isWorldMode) packGeometry.toolbarHeightDp.dp else lcars.wideHeaderMinHeight,
                                        elbowLabel = stringResource(R.string.shell_root_lcars_47),
                                        accentBlockWidth = lcars.sweepAccentBlockWidth,
                                        endCapWidth = lcars.sweepEndCapWidth,
                                        endCapShape = look.navIndicatorShape,
                                        showSweepBar = !isWorldMode,
                                        elbowLabelTestTag = "shell_lcars_elbow_label",
                                        modifier = Modifier
                                            .padding(
                                                horizontal = frameHorizontalPadding,
                                                vertical = if (isWorldMode) 0.dp else lcars.headerVerticalPadding,
                                            )
                                            .testTag("shell_lcars_elbow_header"),
                                    ) {
                                        ShellHeaderRow(
                                            state = state,
                                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.microSpacing),
                                            titleText = state.title.uppercase(),
                                            subtitleText = if (isWorldMode) "" else state.subtitle.uppercase(),
                                            titleStyle = MaterialTheme.typography.titleSmall,
                                            titleColor = cs.primary,
                                            titleFontWeight = FontWeight.Bold,
                                            titleLetterSpacing = lcars.headerTitleLetterSpacing,
                                            subtitleColor = cs.secondary,
                                            trailingActions = {
                                                if (bookTopHeaderMaxWidthDp != null) {
                                                    val wideElbowReservedWidth = spineWidth + wideElbowInnerRadius + panelGap
                                                    HeaderActionIcons(
                                                        state = state,
                                                        reservedLeadingWidthDp = wideElbowReservedWidth + bookTopHeaderClampedWidthDp,
                                                    )
                                                } else {
                                                    HeaderActionIcons(state)
                                                }
                                            },
                                        )
                                    }
                                } else {
                                    val showLeadingElbow = !isWorldMode && !state.isUltraCompactWidth
                                    val showLeadingWorldBadge = isWorldMode && !state.isUltraCompactWidth
                                    val lcarsBadgeLabel = stringResource(R.string.shell_root_lcars_47)
                                    val lcarsLeadingReservedWidth = when {
                                        showLeadingElbow -> {
                                            lcars.compactSpineWidth + lcars.compactElbowInnerRadius + panelGap
                                        }

                                        showLeadingWorldBadge -> {
                                            rememberLcarsWorldBadgeReservedWidth(
                                                label = lcarsBadgeLabel,
                                                panelGap = panelGap,
                                                effectiveFontScale = currentLinkpointWindowClass().effectiveFontScale,
                                                tokens = lcars,
                                            )
                                        }

                                        else -> 0.dp
                                    }
                                    val compactHeaderContent: @Composable () -> Unit = {
                                        ShellHeaderRow(
                                            state = state,
                                            modifier = Modifier.padding(horizontal = if (isWorldMode) 0.dp else LocalLinkpointDensity.current.microSpacing),
                                            titleText = state.title.uppercase(),
                                            subtitleText = if (isWorldMode) "" else state.subtitle.uppercase(),
                                            titleStyle = MaterialTheme.typography.titleSmall,
                                            titleColor = cs.primary,
                                            titleFontWeight = FontWeight.Bold,
                                            titleLetterSpacing = lcars.headerTitleLetterSpacing,
                                            subtitleColor = cs.secondary,
                                            leadingContent =
                                            if (showLeadingWorldBadge) {
                                                {
                                                    LcarsCodeBadge(
                                                        label = lcarsBadgeLabel,
                                                        containerColor = cs.primary,
                                                        contentColor = cs.onPrimary,
                                                        tokens = lcars,
                                                    )
                                                    Spacer(Modifier.width(panelGap))
                                                }
                                            } else {
                                                null
                                            },
                                            trailingActions = {
                                                HeaderActionIcons(
                                                    state = state,
                                                    reservedLeadingWidthDp = lcarsLeadingReservedWidth + bookTopHeaderClampedWidthDp,
                                                )
                                            },
                                        )
                                    }
                                    if (isWorldMode) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = frameHorizontalPadding, vertical = 0.dp)
                                                .testTag("shell_lcars_world_header"),
                                        ) {
                                            compactHeaderContent()
                                        }
                                    } else {
                                        // Compact LCARS concave elbow header + sweep bar (no side rail on phones)
                                        LcarsElbowHeader(
                                            spineWidth = lcars.compactSpineWidth,
                                            barHeight = lcars.compactSweepBarHeight,
                                            outerRadius = lcars.compactElbowOuterRadius,
                                            innerRadius = lcars.compactElbowInnerRadius,
                                            gap = panelGap,
                                            elbowOverhang = lcars.compactElbowInnerRadius,
                                            minHeight = lcars.compactHeaderMinHeight,
                                            elbowLabel = stringResource(R.string.shell_root_lcars_47),
                                            accentBlockWidth = lcars.sweepAccentBlockWidth,
                                            endCapWidth = lcars.sweepEndCapWidth,
                                            endCapShape = look.navIndicatorShape,
                                            showLeadingElbow = showLeadingElbow,
                                            elbowLabelTestTag = "shell_lcars_elbow_label",
                                            modifier = Modifier
                                                .padding(
                                                    horizontal = frameHorizontalPadding,
                                                    vertical = lcars.headerVerticalPadding,
                                                )
                                                .testTag("shell_lcars_elbow_header"),
                                            headerContent = compactHeaderContent,
                                        )
                                    }
                                }
                            }
                        }
                        if (bookTopHeaderMaxWidthDp != null) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.TopStart,
                            ) {
                                lcarsTopBarFrame()
                            }
                        } else {
                            lcarsTopBarFrame()
                        }
                    }

                    if (!omitTopBar && !compactPolicy.isCompactHeight) {
                        Spacer(Modifier.height(if (isWorldMode) panelGap / 2 else panelGap))
                    }

                    // Split-frame body on wide screens; full-width viewport on compact phones
                    val railHostedSubViewKey: String? = if (
                        compactPolicy.useStartRail &&
                        state.selectedDestination in state.navLayout.wideItems
                    ) {
                        val activeMoreSubscreen by host.activeMoreSubscreen.collectAsStateWithLifecycle()
                        val activeWorldToolName by host.activeWorldToolName.collectAsStateWithLifecycle()
                        val activePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
                        val resolvedKey = resolveSubViewKey(
                            destination = state.selectedDestination,
                            activeMoreSubscreen = activeMoreSubscreen,
                            activeWorldToolName = activeWorldToolName,
                            activePeopleHubTab = activePeopleHubTab,
                        )
                        if (
                            resolvedKey != null &&
                            ScreenSubViewRegistry.hasLiveShellConsumer(resolvedKey) &&
                            host.subViews.entriesFor(resolvedKey).isNotEmpty()
                        ) {
                            resolvedKey
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                    val resolvedRailSubViews = if (railHostedSubViewKey != null) {
                        rememberResolvedSubViewState(host = host, screenKey = railHostedSubViewKey)
                    } else {
                        null
                    }
                    Row(
                        modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .imePadding()
                            .padding(
                                start = frameHorizontalPadding,
                                end = frameHorizontalPadding,
                                bottom = if (isWorldMode || compactPolicy.isCompactHeight) {
                                    0.dp
                                } else if (useWideLcarsFrame) {
                                    LocalLinkpointDensity.current.microSpacing
                                } else {
                                    2.dp
                                },
                            ),
                    ) {
                        if (compactPolicy.useStartRail) {
                            val activeSubEntries = resolvedRailSubViews?.entries.orEmpty()
                            val hasInlineSubViews = activeSubEntries.isNotEmpty()
                            val activePrimaryCount = state.navLayout.wideItems.count { state.isDestinationActive(it) }
                            val lcarsBaseHeaderHeight = resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail)
                            ScrollableShellRail(
                                modifier =
                                Modifier
                                    .width(spineWidth)
                                    .fillMaxHeight()
                                    .testTag("shell_lcars_rail"),
                                applySystemBarPadding = false,
                                contentPadding = PaddingValues(vertical = (spacingUnit * 0.2f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing)),
                                baseGap = (listSpacing * 0.5f).coerceIn(2.dp, 6.dp),
                                itemCount = state.navLayout.wideItems.size,
                                subItemCount = activeSubEntries.size,
                                baseItemHeight = 58.dp,
                                baseSubItemHeight = 48.dp,
                                baseHeaderHeight = lcarsBaseHeaderHeight,
                                primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                                primarySubItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                                minHeaderHeight = if (mergeHeaderIntoRail) {
                                    lcarsBaseHeaderHeight
                                } else {
                                    SHELL_FIT_RAIL_MIN_HEADER_HEIGHT
                                },
                                secondaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                                secondarySubItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                                extraFixedHeight = if (hasInlineSubViews) 8.dp else 0.dp,
                                pinnedPrimaryItemCount = activePrimaryCount,
                                overflowFadeColor = cs.background,
                            ) {
                                val railScope = this
                                val fontScale = currentEffectiveFontScale()
                                val labelSmallLineHeightSp = MaterialTheme.typography.labelSmall.lineHeight
                                    .takeIf { it.isSp }
                                    ?.value
                                    ?: LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_DP
                                val isSlimRail = spineWidth <= LCARS_SLIM_RAIL_MAX_WIDTH
                                val itemHorizontalPadding = if (isSlimRail) 4.dp else 6.dp
                                val itemIconSize = if (isSlimRail) 13.dp else 15.dp
                                val labelLetterSpacing = if (isSlimRail) lcars.slimRailLabelLetterSpacing else lcars.labelLetterSpacing
                                val solvedSubItemHeight = maxOf(subItemHeight, SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT)
                                if (mergeHeaderIntoRail) {
                                    val badgeFg = ColorContrast.bestOnColor(
                                        container = cs.primary,
                                        preferred = cs.onPrimary,
                                        alternate = cs.scrim,
                                        minRatio = look.textFloor,
                                    )
                                    ShellCompactRailHeaderSection(
                                        state = state,
                                        topContent = {
                                            LcarsCodeBadge(
                                                label = stringResource(R.string.shell_root_lcars_47),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("shell_lcars_rail_badge"),
                                                containerColor = cs.primary,
                                                contentColor = badgeFg,
                                                tokens = lcars.copy(
                                                    worldBadgeHorizontalPadding = (lcars.worldBadgeHorizontalPadding * 0.5f).coerceAtMost(4.dp),
                                                    worldBadgeVerticalPadding = (lcars.worldBadgeVerticalPadding * 0.5f).coerceAtMost(2.dp),
                                                ),
                                            )
                                        },
                                    )
                                }
                                state.navLayout.wideItems.forEachIndexed { idx, dest ->
                                    val isPrimaryActive = state.selectedDestination == dest
                                    val active = state.isDestinationActive(dest)
                                    val badgeCount = state.badgeCount(dest)
                                    val blockColors = lcarsColors.primaryBlockFor(idx, active)
                                    val bg = blockColors.background
                                    val fg = blockColors.foreground
                                    val codeColor = blockColors.codeColor
                                    val code = lcarsCodeFor(dest)
                                    val resolvedPrimaryHeight = maxOf(itemHeight, SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT)
                                    val isCompactSingleRow = shouldUseCompactSingleRowLcarsRailItem(
                                        itemHeight = resolvedPrimaryHeight,
                                        fontScale = fontScale,
                                        baseLineHeightSp = labelSmallLineHeightSp,
                                    )
                                    val itemVerticalPadding = when {
                                        isCompactSingleRow -> 1.dp
                                        resolvedPrimaryHeight < 54.dp -> 2.dp
                                        else -> 5.dp
                                    }
                                    Row(
                                        modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .railItemModifier(
                                                selected = active,
                                                minHeight = resolvedPrimaryHeight,
                                                destination = dest,
                                            )
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .clip(navShape)
                                            .background(bg)
                                            .then(
                                                lcarsActivePrimaryBorderModifier(
                                                    look = look,
                                                    blockColors = blockColors,
                                                    active = active,
                                                    shape = navShape,
                                                ),
                                            )
                                            .shellTabSelectable(
                                                selected = active,
                                                shape = navShape,
                                                onClick = { state.onSelectDestination(dest) },
                                            )
                                            .shellChatDropTarget(state, dest, navShape)
                                            .padding(horizontal = itemHorizontalPadding, vertical = itemVerticalPadding)
                                            .testTag("nav_tab_${dest.testTagKey}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(if (isSlimRail) 2.dp else 4.dp),
                                    ) {
                                        if (active) {
                                            Box(
                                                modifier = Modifier
                                                    .width(if (isSlimRail) 3.dp else 4.dp)
                                                    .height(if (isCompactSingleRow) 18.dp else 26.dp)
                                                    .clip(look.badgeShape)
                                                    .background(fg)
                                                    .testTag("lcars_nav_${dest.testTagKey}_active_indicator"),
                                            )
                                        }
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = (resolvedPrimaryHeight - itemVerticalPadding * 2).coerceAtLeast(0.dp)),
                                            horizontalAlignment = Alignment.End,
                                            verticalArrangement = if (isCompactSingleRow) Arrangement.Center else Arrangement.SpaceBetween,
                                        ) {
                                            if (isCompactSingleRow) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.End),
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    ShellTabBadge(
                                                        count = badgeCount,
                                                        destination = dest,
                                                        active = active,
                                                    )
                                                    Icon(dest.icon, contentDescription = null, tint = fg, modifier = Modifier.size(itemIconSize))
                                                    Text(
                                                        text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                        letterSpacing = lcars.slimRailLabelLetterSpacing,
                                                        color = fg,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false),
                                                    )
                                                }
                                            } else {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                ) {
                                                    ShellTabBadge(
                                                        count = badgeCount,
                                                        destination = dest,
                                                        active = active,
                                                    )
                                                    Text(
                                                        text = code,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        letterSpacing = if (isSlimRail) lcars.slimRailLabelLetterSpacing else MaterialTheme.typography.labelSmall.letterSpacing,
                                                        color = codeColor,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier
                                                            .weight(1f, fill = false)
                                                            .testTag("lcars_rail_code_${dest.testTagKey}")
                                                            .clearAndSetSemantics {},
                                                    )
                                                    Icon(dest.icon, contentDescription = null, tint = fg, modifier = Modifier.size(itemIconSize))
                                                }
                                                Text(
                                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                    letterSpacing = labelLetterSpacing,
                                                    color = fg,
                                                    textAlign = TextAlign.End,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            }
                                        }
                                    }
                                    if (isPrimaryActive && resolvedRailSubViews != null) {
                                        val subViewKey = resolvedRailSubViews.screenKey
                                        val subEntries = resolvedRailSubViews.entries
                                        val selectedSubId = resolvedRailSubViews.selectedId
                                        val performSubViewAudio = rememberUiAudioPerformer()
                                        val subViewStartIndent = if (isSlimRail) 2.dp else LocalLinkpointDensity.current.listSpacing
                                        val subViewHorizontalPadding = if (isSlimRail) 4.dp else 6.dp
                                        Column(
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(start = subViewStartIndent)
                                                .selectableGroup()
                                                .testTag("lcars_subview_group_${subViewKey.lowercase()}"),
                                            verticalArrangement = Arrangement.spacedBy(itemSpacing),
                                        ) {
                                            val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
                                            subEntries.forEach { entry ->
                                                val isSubActive = entry.id == selectedSubId
                                                val segColors = lcarsColors.subViewBlockFor(isSubActive)
                                                val segBg = segColors.background
                                                val segFg = segColors.foreground
                                                val segCodeColor = segColors.codeColor
                                                val fullLabel = entry.labelRes?.let { stringResource(it) } ?: entry.label
                                                val shortLabel = (entry.shortLabelRes ?: entry.labelRes)
                                                    ?.let { stringResource(it) }
                                                    ?: entry.shortLabel
                                                val badgeCount = resolvedRailSubViews.badgeCount(entry)
                                                val badgeLabel = formatShellBadgeCount(badgeCount)
                                                val rowContentDescription = if (badgeCount > 0) {
                                                    val unreadSemantics = pluralStringResource(
                                                        R.plurals.shell_tab_unread_count,
                                                        badgeCount,
                                                        badgeCount,
                                                    )
                                                    "$fullLabel, $unreadSemantics"
                                                } else {
                                                    fullLabel
                                                }
                                                ThemedSurface(
                                                    role = ThemedSurfaceRole.TILE,
                                                    shape = navShape,
                                                    containerColor = segBg,
                                                    border = segColors.borderColor.takeIf { it != Color.Unspecified && it.alpha > 0f }?.let { look.borderStroke(color = it) },
                                                    useDefaultBorder = false,
                                                    modifier =
                                                    with(railScope) {
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .minimumInteractiveComponentSize()
                                                            .railItemModifier(selected = isSubActive, minHeight = solvedSubItemHeight)
                                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    }
                                                        .shellTabSelectable(
                                                            selected = isSubActive,
                                                            shape = navShape,
                                                            onClick = {
                                                                if (!isSubActive) {
                                                                    performSubViewAudio(UiInteractionSound.TAB_SWITCH)
                                                                }
                                                                resolvedRailSubViews.onSelect(entry.id)
                                                            },
                                                        )
                                                        .semantics(mergeDescendants = true) {
                                                            contentDescription = rowContentDescription
                                                        }
                                                        .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}"),
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = subViewHorizontalPadding, vertical = if (railScope.fitMetrics.compressionPass > 0) 0.dp else LocalLinkpointDensity.current.microSpacing),
                                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        if (isSubActive) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .width(if (isSlimRail) 3.dp else 4.dp)
                                                                    .height(18.dp)
                                                                    .clip(look.badgeShape)
                                                                    .background(segFg)
                                                                    .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}_active_indicator"),
                                                            )
                                                        }
                                                        LcarsDecorativeText(
                                                            text = shortLabel.uppercase(activeLocale),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = if (isSubActive) FontWeight.Bold else FontWeight.Medium,
                                                            color = segFg,
                                                            maxLines = if (railScope.fitMetrics.compressionPass > 0) 1 else 2,
                                                            softWrap = true,
                                                            overflow = TextOverflow.Ellipsis,
                                                            testTagValue = "lcars_subview_${subViewKey.lowercase()}_${entry.id}_label",
                                                            recordDecorativeLabel = true,
                                                            modifier = Modifier.weight(1f),
                                                        )
                                                        if (badgeLabel != null) {
                                                            Box(
                                                                contentAlignment = Alignment.Center,
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                                                    .clip(look.badgeShape)
                                                                    .background(segColors.badgeBackground)
                                                                    .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp)
                                                                    .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}_badge"),
                                                            ) {
                                                                LcarsDecorativeText(
                                                                    text = badgeLabel,
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = segColors.badgeForeground,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    recordDecorativeLabel = true,
                                                                )
                                                            }
                                                        }
                                                        if (!isSlimRail && entry.code.isNotBlank()) {
                                                            LcarsDecorativeText(
                                                                text = entry.code,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = segCodeColor,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                testTagValue = "lcars_subview_${subViewKey.lowercase()}_${entry.id}_code",
                                                                recordDecorativeLabel = true,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                // Decorative LCARS lower spine fill block with zero minimum height:
                                // absorbs slack when uncompressed and collapses before shrinking nav items.
                                val terminatorHeight = if (fitMetrics.compressionPass == 0 && remainingHeight > itemSpacing) {
                                    (remainingHeight - itemSpacing).coerceAtLeast(0.dp)
                                } else {
                                    0.dp
                                }
                                if (terminatorHeight >= 18.dp) {
                                    Box(
                                        modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(terminatorHeight.coerceAtMost(48.dp))
                                            .clip(lcars.lowerSpineCapShape)
                                            .background(lcarsColors.lowerSpineBackground)
                                            .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 3.dp),
                                        contentAlignment = Alignment.BottomEnd,
                                    ) {
                                        LcarsDecorativeText(
                                            text = stringResource(R.string.shell_root_47_ok),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = lcarsColors.lowerSpineForeground,
                                            testTagValue = "shell_lcars_lower_spine_terminator",
                                            recordDecorativeLabel = true,
                                        )
                                    }
                                } else if (terminatorHeight > 0.dp) {
                                    Box(
                                        modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(terminatorHeight)
                                            .clip(lcars.lowerSpineCapShape)
                                            .background(lcarsColors.lowerSpineBackground),
                                    )
                                }
                            }

                            Spacer(Modifier.width(panelGap))
                        }

                        // Main content viewport nestled inside the LCARS elbow (or full-width on compact)
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            shape = look.panelShape,
                            containerColor = cs.surface,
                            contentColor = cs.onSurface,
                            border = chromeBorder,
                            useDefaultBorder = false,
                            tonalElevation = chromeElevation,
                            shadowElevation = chromeElevation,
                        ) {
                            CompositionLocalProvider(
                                LocalLcarsRailHostedSubViewKey provides resolvedRailSubViews?.screenKey,
                                LocalShellBottomChromeHeightDp provides lcarsBottomChromeHeightDp,
                            ) {
                                ShellCompactMergedHeaderContent(
                                    host = state.host,
                                    merged = omitTopBar,
                                    content = content,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val LCARS_DUAL_RING_SEPARATOR_WIDTH = 1.5.dp

@Composable
private fun lcarsActivePrimaryBorderModifier(
    look: ResolvedLook,
    blockColors: LcarsRailBlockColors,
    active: Boolean,
    shape: Shape,
): Modifier {
    val hasActiveBorder = active &&
        blockColors.borderColor != Color.Unspecified &&
        blockColors.borderColor.alpha > 0f
    if (!hasActiveBorder) return Modifier
    val outerWidth = look.emphasisBorderWidth()
    val hasSeparator = blockColors.borderSeparatorColor != Color.Unspecified &&
        blockColors.borderSeparatorColor.alpha > 0f
    // Modifier.border draws after drawContent(), so the outer stroke comes first in the chain
    // and paints over the outer half of the wider inner separator stroke.
    return if (hasSeparator) {
        Modifier
            .themedBorder(
                border = look.borderStroke(
                    color = blockColors.borderColor,
                    width = outerWidth,
                    enforceContrast = false,
                ),
                shape = shape,
                enforceContrast = false,
            )
            .themedBorder(
                border = look.borderStroke(
                    color = blockColors.borderSeparatorColor,
                    width = outerWidth + LCARS_DUAL_RING_SEPARATOR_WIDTH,
                    enforceContrast = false,
                ),
                shape = shape,
                enforceContrast = false,
            )
    } else {
        Modifier.themedBorder(
            border = look.borderStroke(
                color = blockColors.borderColor,
                width = outerWidth,
                enforceContrast = false,
            ),
            shape = shape,
            enforceContrast = false,
        )
    }
}
