package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LCARS_ELBOW_LABEL_MAX_FONT_SCALE
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import kotlin.math.ceil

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
    railWidth: Dp = LookResolver.standardLcarsTokens().compactSpineWidth,
    railGap: Dp = LookResolver.standardLcarsTokens().worldRailGap,
    frameHorizontalPadding: Dp = LookResolver.lcarsTokensFor(LayoutPacks.LCARS).worldHeaderHorizontalPadding,
    topBarHeight: Dp = if (compactPolicy.isCompactHeight) {
        LookResolver.standardLcarsTokens().worldTopBarCompactHeight
    } else {
        LookResolver.standardLcarsTokens().worldTopBarHeight
    },
    bottomBarHeight: Dp = LookResolver.standardLcarsTokens().worldBottomBarHeight,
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
    overflowTriggerWidth: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
): Dp = if (collapseTopBarIntoBottomBar) {
    (viewportWidth - overflowTriggerWidth - barHorizontalPadding).coerceAtLeast(0.dp)
} else {
    viewportWidth
}

/**
 * Computes the vertical chrome budget reserved for the merged LCARS start-rail header
 * (`LcarsCodeBadge` stacked above the `48.dp` [ShellCompactRailHeaderSection] trigger).
 *
 * Caps effective font scaling at [maxFontScale] (default [LCARS_ELBOW_LABEL_MAX_FONT_SCALE],
 * `1.35f`) to match decorative [app.linkpoint.viewer.ui.components.LcarsCodeBadge] text scaling,
 * scaling the badge height from `ceil(labelSmallLineHeightSp * cappedScale)` plus vertical padding
 * (`badgeVerticalPadding * 2`), floored at [minBadgeHeight] (`20.dp` at standard density). Preserves
 * `72.dp` at `1.0x` standard `16.sp` `labelSmall` text while capping at `78.dp` (`1.5x`–`2.0x`
 * standard) and `86.dp` (`1.5x`–`2.0x` Large Type).
 */
internal fun resolveLcarsRailBaseHeaderHeight(
    mergeHeaderIntoRail: Boolean,
    effectiveFontScale: Float = 1f,
    labelSmallLineHeightSp: Float = LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP,
    badgeVerticalPadding: Dp = LookResolver.standardLcarsTokens().railMergedBadgeVerticalPadding,
    maxFontScale: Float = LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
    minBadgeHeight: Dp = LookResolver.standardLcarsTokens().railMergedBadgeHeight,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): Dp {
    if (!mergeHeaderIntoRail) return 0.dp
    val safeFontScale = effectiveFontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val safeMaxFontScale = maxFontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val cappedScale = safeFontScale.coerceAtMost(safeMaxFontScale)
    val safeLabelLineHeight = labelSmallLineHeightSp.takeIf { it.isFinite() && it > 0f }
        ?: LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP
    val safeBadgeVerticalPadding = badgeVerticalPadding
        .takeIf { it.value.isFinite() }
        ?.coerceAtLeast(0.dp)
        ?: 0.dp
    val scaledBadgeHeight = maxOf(
        minBadgeHeight,
        ceil(safeLabelLineHeight * cappedScale).dp + (safeBadgeVerticalPadding * 2),
    )
    val safePillSpacing = sanitizeShellRailBudgetDp(safetyPillSpacing)
    val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
        activeSafetyPillCount = activeSafetyPillCount,
        pillSpacing = safePillSpacing,
    )
    return scaledBadgeHeight + safePillSpacing + compactHeaderHeight
}

/**
 * Computes the minimum height required to display the decorative `"47-OK"` label inside the
 * lower-spine LCARS terminator without vertical clipping.
 *
 * Caps effective font scaling at [maxFontScale] (default [LCARS_ELBOW_LABEL_MAX_FONT_SCALE],
 * `1.35f`) so the label remains proportional inside the `48.dp` terminator cap, and returns
 * `ceil(labelSmallLineHeightSp * cappedScale).dp + (verticalPadding * 2)`.
 */
internal fun resolveLcarsTerminatorMinLabelHeight(
    effectiveFontScale: Float = 1f,
    labelSmallLineHeightSp: Float = LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP,
    verticalPadding: Dp = LookResolver.standardLcarsTokens().terminatorVerticalPadding,
    maxFontScale: Float = LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
): Dp {
    val safeFontScale = effectiveFontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val safeMaxFontScale = maxFontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val cappedScale = safeFontScale.coerceAtMost(safeMaxFontScale)
    val safeLineHeightSp = labelSmallLineHeightSp.takeIf { it.isFinite() && it > 0f }
        ?: LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP
    val safeVerticalPadding = verticalPadding
        .takeIf { it.value.isFinite() }
        ?.coerceAtLeast(0.dp)
        ?: 0.dp
    return ceil(safeLineHeightSp * cappedScale).dp + (safeVerticalPadding * 2)
}

/**
 * Caps decorative font scaling on the lower-spine LCARS terminator label [TextStyle] when
 * [fontScale] exceeds [maxFontScale] (default [LCARS_ELBOW_LABEL_MAX_FONT_SCALE], `1.35f`),
 * scaling `fontSize` and `lineHeight` down by `cappedScale / safeFontScale` to match
 * `resolveLcarsElbowLabelStyle`.
 */
internal fun resolveLcarsTerminatorLabelStyle(
    baseStyle: TextStyle,
    fontScale: Float,
    maxFontScale: Float = LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
): TextStyle {
    val safeFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val safeMaxFontScale = maxFontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val cappedScale = safeFontScale.coerceAtMost(safeMaxFontScale)
    val glyphScaleFactor = if (safeFontScale > safeMaxFontScale) {
        cappedScale / safeFontScale
    } else {
        1f
    }
    if (glyphScaleFactor >= 1f) return baseStyle
    val adjustedFontSize = if (baseStyle.fontSize.isSp) {
        baseStyle.fontSize * glyphScaleFactor
    } else {
        baseStyle.fontSize
    }
    val adjustedLineHeight = if (baseStyle.lineHeight.isSp) {
        baseStyle.lineHeight * glyphScaleFactor
    } else {
        baseStyle.lineHeight
    }
    return baseStyle.copy(
        fontSize = adjustedFontSize,
        lineHeight = adjustedLineHeight,
    )
}

internal const val LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP = 16f

/**
 * Returns `true` when an LCARS rail item should collapse from its two-row stacked layout
 * (`01-CHT` code + icon above the uppercase label) into a single-row compact [Row].
 *
 * Standard tablet and wide-rail heights (`48.dp..58.dp`, including Pass 1 compression at `768.dp`
 * viewport height) stay two-row so numeric codes remain visible; collapse triggers when
 * [itemHeight] drops below [minTwoRowBaseHeight] (`44.dp` at standard density) or when high
 * [fontScale] / expanded [baseLineHeightSp] (such as in-app Large Type `22.sp` `labelSmall` line
 * height) prevents two rows from fitting cleanly without vertical clipping.
 */
internal fun shouldUseCompactSingleRowLcarsRailItem(
    itemHeight: Dp,
    fontScale: Float = 1f,
    baseLineHeightSp: Float = LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP,
    minTwoRowBaseHeight: Dp = LookResolver.standardLcarsTokens().railTwoRowMinHeight,
    minVerticalPadding: Dp = LookResolver.standardLcarsTokens().railTwoRowMinVerticalPadding,
): Boolean {
    val safeFontScale = fontScale.coerceAtLeast(1f)
    val safeBaseLineHeight = baseLineHeightSp.takeIf { it.isFinite() && it > 0f }
        ?: LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP
    val safeMinHeight = minTwoRowBaseHeight.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeMinVerticalPadding = minVerticalPadding.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val minTwoRowHeight = maxOf(
        safeMinHeight,
        (safeBaseLineHeight * 2f * safeFontScale).dp + safeMinVerticalPadding,
    )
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
    val imeVisible = rememberEffectiveImeVisible()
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
            topBarVerticalPadding = lcars.worldTopBarVerticalPadding,
        )
        val worldBottomBarHeight = resolveLcarsWorldBottomBarHeight(
            dockBarHeight = dockBarHeight,
            tabVerticalPadding = LocalLinkpointDensity.current.microSpacing,
            effectiveFontScale = effectiveFontScale,
            labelSmallLineHeightSp = labelSmallLineHeightSp,
            activeIndicatorHeight = lcars.activeTabIndicatorHeight,
            barVerticalPadding = lcars.worldBottomBarVerticalPadding,
            tabIconSize = lcars.compactNavTabIconSize,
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
        val lcarsCtx = LcarsSplitFrameContext(
            state = state,
            cs = cs,
            look = look,
            lcars = lcars,
            packGeometry = packGeometry,
            panelGap = panelGap,
            dockBarHeight = dockBarHeight,
            chromeBorder = chromeBorder,
            chromeRuleWidth = chromeRuleWidth,
            chromeElevation = chromeElevation,
            isWorldMode = isWorldMode,
            spineWidth = spineWidth,
            navShape = navShape,
            spacingUnit = spacingUnit,
            listSpacing = listSpacing,
            lcarsColors = lcarsColors,
            compactPolicy = compactPolicy,
            useWideLcarsFrame = useWideLcarsFrame,
            showCompactBottomBar = showCompactBottomBar,
            mergeHeaderIntoRail = mergeHeaderIntoRail,
            omitTopBar = omitTopBar,
            frameHorizontalPadding = frameHorizontalPadding,
            lcarsViewportWidth = lcarsViewportWidth,
            bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
            lcarsStartInsetDp = lcarsStartInsetDp,
            worldChromePolicy = worldChromePolicy,
        )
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
                        applyWorldBottomClearance = true,
                    )
                },
                bottomBar = { LcarsCompactBottomNavBar(lcarsCtx) },
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
            ) { pad ->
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
                    LcarsTopHeaderBand(lcarsCtx)

                    if (!omitTopBar && !compactPolicy.isCompactHeight) {
                        Spacer(Modifier.height(if (isWorldMode) panelGap / 2 else panelGap))
                    }

                    // Split-frame body on wide screens; full-width viewport on compact phones
                    val resolvedRailSubViews = rememberLcarsRailSubViews(
                        host = host,
                        selectedDestination = state.selectedDestination,
                        wideItems = state.navLayout.wideItems,
                        useStartRail = compactPolicy.useStartRail,
                    )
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
                                } else {
                                    LocalLinkpointDensity.current.microSpacing
                                },
                            ),
                    ) {
                        LcarsStartRailSpine(
                            ctx = lcarsCtx,
                            resolvedRailSubViews = resolvedRailSubViews,
                        )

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
