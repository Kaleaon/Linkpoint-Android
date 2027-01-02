package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.macAquaPinstripe

/*
 * The Mac OS X Aqua classic shell (MacAquaShell), extracted verbatim from
 * ClassicAppShells.kt so that file stays within its shrinking
 * file-size ratchet budget. Same package; callers unchanged.
 *
 * 17. Mac OS X Aqua: Jaguar/Panther brushed horizontal pinstripe header, left-aligned
 * translucent traffic-light gel controls, and floating refractive glass Dock with active dot.
 *
 * Extracted from ClassicAppShells.kt so that file stays within its shrinking
 * file-size ratchet budget. Same package; callers unchanged.
 */
internal fun resolveMacAquaInactiveTabContentColor(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): Color {
    val opaqueBase = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val isLightBackdrop = ColorContrast.isLightSurface(opaqueBase)
    val porcelainHighlight = ColorContrast.aquaPorcelainHighlightFor(
        colorScheme = colorScheme,
        isLightBackdrop = isLightBackdrop,
        specularHighlight = specularHighlight,
    )
    return ColorContrast.bestOnAquaPorcelainColor(
        base = opaqueBase,
        highlight = porcelainHighlight,
        shadow = colorScheme.scrim,
        preferred = colorScheme.onSurfaceVariant,
        alternate = colorScheme.onSurface,
        isLightBackdrop = isLightBackdrop,
        minRatio = policy.textFloor,
    )
}

@Composable
internal fun MacAquaShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = state.layout
    val look = state.look
    val glassEnabled = LocalGlassEffectsEnabled.current
    val aquaPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
    val navShape = look.navIndicatorShape
    val railTabGelStyle = resolveMacAquaTabGelStyle(
        layout = layout,
        primaryContainer = cs.primaryContainer,
        primary = cs.primary,
        specularHighlight = lp.specularHighlight,
        onPrimaryContainer = cs.onPrimaryContainer,
        policy = aquaPolicy,
        onPrimary = cs.onPrimary,
        scrim = cs.scrim,
    )
    val dockTabGelStyle = resolveMacAquaTabGelStyle(
        layout = layout,
        primaryContainer = cs.primaryContainer,
        primary = cs.primary,
        specularHighlight = lp.specularHighlight,
        onPrimaryContainer = cs.onPrimaryContainer,
        policy = aquaPolicy,
        onPrimary = cs.onPrimary,
        scrim = cs.scrim,
        baseAlpha = 0.92f,
    )
    val inactiveTabContentColor = resolveMacAquaInactiveTabContentColor(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        policy = aquaPolicy,
    )
    val spacingUnit = layout.spacingUnit
    val listSpacing = look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
    val dockContainerShape = RoundedCornerShape(layout.cornerLarge)
    val compactPolicy = rememberShellCompactHeightPolicy(state)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_mac_aqua_root"),
    ) {
        if (compactPolicy.useStartRail) {
            Box(
                modifier = Modifier
                    .safeStartRailPadding()
                    .padding(start = panelGap, top = panelGap, bottom = panelGap)
                    .fillMaxHeight(),
            ) {
                val railBaseGap = (panelGap * 0.8f).coerceIn(6.dp, 10.dp)
                val compactRailHeaderTopPadding = LocalLinkpointDensity.current.microSpacing
                val compactRailHeaderExtraHeight = compactRailHeaderTopPadding + 12.dp + SHELL_COMPACT_RAIL_HEADER_STACK_GAP
                val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
                    rememberActiveCompactRailSafetyPillCount(state)
                } else {
                    0
                }
                val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
                    SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
                )
                val railBudget = resolveShellRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                    dividerThickness = chromeRuleWidth,
                    baseExtraFixedHeight = if (compactPolicy.mergeHeaderIntoRail) compactRailHeaderExtraHeight else 0.dp,
                    activeSafetyPillCount = activeSafetyPillCount,
                    safetyPillSpacing = safetyPillSpacing,
                )
                val effectiveFontScale = currentEffectiveFontScale()
                val railLabelLineHeight = currentRailLabelLineHeight()
                DecoratedScrollableShellRail(
                    color = cs.surfaceContainerHigh,
                    baseWidth = resolvePackRailBaseWidth(packGeometry),
                    shape = dockContainerShape,
                    border = chromeBorder,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    applySystemBarPadding = false,
                    applySurfaceTreatment = true,
                    modifier = Modifier.testTag("shell_mac_aqua_rail"),
                    contentPadding = PaddingValues(
                        vertical = LocalLinkpointDensity.current.listSpacing,
                        horizontal = LocalLinkpointDensity.current.compactSpacing,
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    baseGap = railBaseGap,
                    itemCount = state.navLayout.wideItems.size,
                    baseItemHeight = 70.dp,
                    baseHeaderHeight = railBudget.baseHeaderHeight,
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = effectiveFontScale,
                        labelLineHeight = railLabelLineHeight,
                        extraChromeHeight = 4.dp,
                    ),
                    minHeaderHeight = railBudget.minHeaderHeight,
                    extraFixedHeight = railBudget.extraFixedHeight,
                    labelLineHeight = railLabelLineHeight,
                ) {
                    val isCompressed = fitMetrics.compressionPass > 0
                    if (compactPolicy.mergeHeaderIntoRail) {
                        ShellCompactRailHeaderSection(
                            state = state,
                            modifier = Modifier
                                .clip(navShape)
                                .macAquaPinstripe(
                                    base = cs.surfaceContainerHigh,
                                    stripeColor = cs.onSurface,
                                )
                                .padding(top = compactRailHeaderTopPadding),
                            iconTint = look.macAquaPinstripeForeground,
                            topContent = {
                                MacAquaTrafficLights()
                            },
                        )
                        ThemedHorizontalDivider(thickness = chromeRuleWidth)
                    }
                    state.navLayout.wideItems.forEach { dest ->
                        val active = state.isWideDestinationActive(dest)
                        val itemModifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .then(
                                if (active) {
                                    Modifier.macAquaGel(
                                        base = railTabGelStyle.base,
                                        highlight = railTabGelStyle.highlight,
                                        cornerRadius = railTabGelStyle.cornerRadius,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .padding(
                                vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                                horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                            )
                            .testTag("nav_tab_${dest.testTagKey}")
                        ShellVerticalRailItemContent(
                            destination = dest,
                            badgeCount = state.badgeCount(dest),
                            active = active,
                            isCompressed = isCompressed,
                            iconTint = if (active) railTabGelStyle.contentColor else inactiveTabContentColor,
                            labelText = localizedTabLabel(dest, useRailLabel = true),
                            modifier = itemModifier,
                            iconSize = if (isCompressed) 18.dp else 20.dp,
                            labelColor = if (active) railTabGelStyle.contentColor else inactiveTabContentColor,
                            trailingChrome = if (active) {
                                {
                                    Box(
                                        modifier = Modifier
                                            .size(if (isCompressed) 4.dp else 5.dp)
                                            .clip(look.badgeShape)
                                            .background(railTabGelStyle.activeDotColor)
                                            .testTag("mac_aqua_active_dot_${dest.testTagKey}"),
                                    )
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.macAquaPinstripe(base = cs.surfaceContainerHigh, stripeColor = cs.onSurface),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = collapseHeader,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleFontWeight = FontWeight.SemiBold,
                            titleColor = look.macAquaPinstripeForeground,
                            subtitleColor = look.macAquaPinstripeSecondaryForeground,
                            leadingContent = {
                                Box(Modifier.padding(end = LocalLinkpointDensity.current.listSpacing)) {
                                    MacAquaTrafficLights()
                                }
                            },
                            collapseToSingleLine = collapseHeader,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.screenPadding,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                bottom = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                        )
                    }
                }
            },
            bottomBar = {
                val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                    viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                )
                val dockAvailableWidthDp = rememberFloatingDockAvailableWidthDp(
                    outerHorizontalMarginDp = panelGap,
                    bookDockWidthDp = bookLeadingPaneWidthDp,
                    viewportWidthDp = state.viewportWidthDp,
                )
                val aquaBarHorizontalPadding = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp)
                val aquaInterTabSpacing = (listSpacing * 0.4f).coerceIn(2.dp, 6.dp)
                val aquaTabHorizontalPadding = 2.dp
                val aquaItemCount = state.navLayout.compactItems.size.coerceAtLeast(1)
                val aquaEqualSlotWidthDp = (
                    dockAvailableWidthDp - aquaBarHorizontalPadding * 2 -
                        aquaInterTabSpacing * (aquaItemCount - 1)
                    ) / aquaItemCount
                // Inner capsule width (340dp at a 360dp viewport) trips the compact
                // scroll threshold even when every label fits an equal slot; keep the
                // six-tab bar fully visible when labels fit. Book posture keeps threshold scroll.
                val aquaPreferNonScrollWhenLabelsFit = bookLeadingPaneWidthDp == null &&
                    aquaEqualSlotWidthDp >= LocalLinkpointDensity.current.minTouchTarget
                val aquaDockContent: @Composable () -> Unit = {
                    Box(
                        modifier = Modifier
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
                            .padding(horizontal = panelGap, vertical = (panelGap * 0.5f).coerceAtLeast(LocalLinkpointDensity.current.microSpacing)),
                    ) {
                        ShellBottomBarContainer(
                            minHeight = dockBarHeight,
                            color = cs.surfaceContainerHigh,
                            shape = dockContainerShape,
                            border = chromeBorder,
                            tonalElevation = chromeElevation,
                            shadowElevation = chromeElevation,
                            applySystemBarPadding = false,
                            applySurfaceTreatment = true,
                            verticalArrangement = Arrangement.Center,
                            clampToBookLeadingPane = false,
                            availableWidthDpOverride = dockAvailableWidthDp,
                            containerModifier = Modifier.testTag("shell_mac_aqua_dock"),
                        ) {
                            AdaptiveCompactNavBar(
                                items = state.navLayout.compactItems,
                                selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                overflowFadeColor = cs.surfaceContainerHigh,
                                contentPadding = PaddingValues(
                                    horizontal = aquaBarHorizontalPadding,
                                    vertical = LocalLinkpointDensity.current.microSpacing,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(aquaInterTabSpacing),
                                scrollHorizontalArrangement = Arrangement.spacedBy(aquaInterTabSpacing),
                                overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                overflowTabHorizontalPadding = aquaTabHorizontalPadding,
                                preferNonScrollWhenLabelsFit = aquaPreferNonScrollWhenLabelsFit,
                            ) { dest, itemModifier, isScrollable ->
                                val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                Column(
                                    modifier = itemModifier
                                        .defaultMinSize(minHeight = 52.dp)
                                        .clip(navShape)
                                        .then(
                                            if (active) {
                                                Modifier.macAquaGel(
                                                    base = dockTabGelStyle.base,
                                                    highlight = dockTabGelStyle.highlight,
                                                    cornerRadius = dockTabGelStyle.cornerRadius,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .shellTabSelectable(
                                            selected = active,
                                            shape = navShape,
                                            onClick = { state.onSelectDestination(dest) },
                                        )
                                        .padding(vertical = LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else aquaTabHorizontalPadding)
                                        .testTag("nav_tab_${dest.testTagKey}"),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) dockTabGelStyle.contentColor else inactiveTabContentColor,
                                        iconSize = 19.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (active) dockTabGelStyle.contentColor else inactiveTabContentColor,
                                        maxLines = 1,
                                        softWrap = !isScrollable,
                                        overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                    // Iconic OS X Dock active indicator dot
                                    Box(
                                        modifier = Modifier
                                            .size(if (active) 4.dp else 0.dp)
                                            .clip(look.badgeShape)
                                            .background(if (active) dockTabGelStyle.activeDotColor else Color.Transparent)
                                            .then(
                                                if (active) {
                                                    Modifier.testTag("mac_aqua_active_dot_${dest.testTagKey}")
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }
                if (bookLeadingPaneWidthDp != null) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        aquaDockContent()
                    }
                } else {
                    aquaDockContent()
                }
            },
            content = content,
        )
    }
}
