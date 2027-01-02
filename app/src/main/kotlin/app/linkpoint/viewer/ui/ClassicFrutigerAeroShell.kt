package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.FrutigerAeroGlossWeights
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossWeights
import app.linkpoint.viewer.ui.components.themedInteractiveState

internal fun resolveFrutigerAeroChromeBase(
    color: Color,
    glassAlpha: Float,
    glassEnabled: Boolean,
): Color = color.copy(alpha = if (glassEnabled) glassAlpha else 1f)

@Immutable
internal data class FrutigerAeroStartOrbColors(
    val orbCoreColor: Color,
    val orbGlowColor: Color,
    val orbHighlight: Color,
    val glossWeights: FrutigerAeroGlossWeights,
    val iconTint: Color,
)

private fun calibrateOrbCoreForGlossEnvelope(
    fill: Color,
    highlight: Color,
    minRatio: Double,
): Color {
    val alpha = fill.alpha
    fun minEndpointRatio(endpoint: Color, candidate: Color): Double = ColorContrast.aeroGlossCompositeEnvelope(
        base = candidate,
        highlight = highlight,
        alpha = alpha,
    ).minOf { ColorContrast.contrastRatio(endpoint, it) }

    val whiteRatio = minEndpointRatio(ColorContrast.WHITE, fill)
    val blackRatio = minEndpointRatio(ColorContrast.BLACK, fill)
    if (maxOf(whiteRatio, blackRatio) >= minRatio) return fill

    val opaque = fill.copy(alpha = 1f)
    val endpoint = if (whiteRatio >= blackRatio) ColorContrast.WHITE else ColorContrast.BLACK
    val away = if (endpoint == ColorContrast.WHITE) ColorContrast.BLACK else ColorContrast.WHITE
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) / 2f
        val candidate = ColorContrast.blend(opaque, away, mid).copy(alpha = alpha)
        if (minEndpointRatio(endpoint, candidate) >= minRatio) hi = mid else lo = mid
    }
    return ColorContrast.blend(opaque, away, hi).copy(alpha = alpha)
}

/**
 * Resolves the Frutiger Aero Start orb core color, luminance-clamped gloss weights, and
 * WCAG 2.2 AA icon tint against both the unglossed base and worst-case peak-glossed surface.
 */
internal fun resolveFrutigerAeroStartOrbColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    selected: Boolean,
    glassEnabled: Boolean,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    minRimRatio: Double = ColorContrast.WCAG_AA_CHROME,
    highContrast: Boolean = false,
): FrutigerAeroStartOrbColors {
    val effectiveGlassEnabled = glassEnabled && !highContrast
    val rawOrbCoreColor = resolveFrutigerAeroChromeBase(
        color = if (selected) colorScheme.primary else colorScheme.primaryContainer,
        glassAlpha = if (selected) 0.96f else 0.90f,
        glassEnabled = effectiveGlassEnabled,
    )
    val orbCoreColor = if (highContrast) {
        rawOrbCoreColor
    } else {
        calibrateOrbCoreForGlossEnvelope(
            fill = rawOrbCoreColor,
            highlight = specularHighlight,
            minRatio = minRatio,
        )
    }
    val orbGlowColor = if (selected) colorScheme.primary else colorScheme.tertiary
    val glossWeights = resolveFrutigerAeroGlossWeights(
        base = orbCoreColor,
        accent = orbGlowColor,
        glassEnabled = effectiveGlassEnabled,
        minRimRatio = minRimRatio,
        highContrast = highContrast,
        highlight = specularHighlight,
    )
    val iconTint = ColorContrast.bestOnGlossedColor(
        base = glossWeights.effectiveBase,
        highlight = specularHighlight,
        preferred = if (selected) colorScheme.onPrimary else colorScheme.onPrimaryContainer,
        alternate = colorScheme.onSurface,
        minRatio = minRatio,
    )
    return FrutigerAeroStartOrbColors(
        orbCoreColor = orbCoreColor,
        orbGlowColor = orbGlowColor,
        orbHighlight = specularHighlight,
        glossWeights = glossWeights,
        iconTint = iconTint,
    )
}

@Composable
internal fun FrutigerAeroStartOrb(
    selected: Boolean,
    glassEnabled: Boolean,
    rimWidth: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    badgeCount: Int = 0,
    highContrast: Boolean = LocalLinkpointLook.current.highContrast,
    minRimRatio: Double = LocalLinkpointLook.current.chromeFloor,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val effectiveGlassEnabled = glassEnabled && !highContrast
    val orbShape = look.badgeShape
    val interactionSource = remember { MutableInteractionSource() }
    val startMenuCd = stringResource(R.string.shell_classic_start_menu)
    val orbColors = resolveFrutigerAeroStartOrbColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        selected = selected,
        glassEnabled = effectiveGlassEnabled,
        minRatio = look.textFloor,
        minRimRatio = minRimRatio,
        highContrast = highContrast,
    )
    val iconSize = if (size < 40.dp) 16.dp else 18.dp

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = size, minHeight = size)
            .size(size)
            .semantics {
                contentDescription = startMenuCd
                this.selected = selected
            }
            .shellTabFocusRing(interactionSource, orbShape)
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = true,
                shape = orbShape,
                pointerIcon = PointerIcon.Hand,
                drawBorder = false,
            )
            .audioClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = false),
                role = Role.Button,
                // ui-audio-quiet: destination switch audio is dispatched centrally on route change
                sound = null,
                onClick = onClick,
            )
            .drawBehind {
                val center = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
                val fullRadius = this.size.minDimension * 0.5f
                val orbRadius = (fullRadius - 4.dp.toPx()).coerceAtLeast(14.dp.toPx())
                if (!highContrast && (selected || effectiveGlassEnabled)) {
                    val haloAlpha = when {
                        selected && effectiveGlassEnabled -> 0.52f
                        selected -> 0.36f
                        else -> 0.22f
                    }
                    drawCircle(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.0f to orbColors.orbGlowColor.copy(alpha = haloAlpha),
                                0.72f to orbColors.orbGlowColor.copy(alpha = haloAlpha * 0.45f),
                                1.0f to Color.Transparent,
                            ),
                            center = center,
                            radius = fullRadius,
                        ),
                        radius = fullRadius,
                        center = center,
                    )
                }
                drawFrutigerAeroOrbGloss(
                    center = center,
                    radius = orbRadius,
                    base = orbColors.orbCoreColor,
                    accent = orbColors.orbGlowColor,
                    highlight = orbColors.orbHighlight,
                    glassEnabled = effectiveGlassEnabled,
                    borderColor = orbColors.glossWeights.outerRimColor,
                    borderWidthPx = rimWidth.toPx(),
                    minRimRatio = minRimRatio,
                    highContrast = highContrast,
                )
            }
            .testTag("aero_start_orb_button"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LinkpointIcons.Nav.TilesGrid,
            contentDescription = null,
            tint = orbColors.iconTint,
            modifier = Modifier.size(iconSize),
        )
        if (badgeCount > 0) {
            ShellTabBadge(
                count = badgeCount,
                destination = NavDestination.MORE,
                active = selected,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

/**
 * 15. Frutiger Aero (Vista / 7 Glossy Glass): wet-glass 48% specular horizon reflection,
 * luminous aurora border aura, and glowing Aero Glass bottom taskbar with Start orb.
 */
@Composable
internal fun FrutigerAeroShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = state.layout
    val look = state.look
    val glassEnabled = LocalGlassEffectsEnabled.current
    val effectiveGlassEnabled = look.surfaceTreatment == SurfaceTreatment.GLOSS && glassEnabled
    val aeroColors = resolveFrutigerAeroShellContrastColors(
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        minTextContrast = look.textFloor,
        minChromeContrast = look.chromeFloor,
    )
    val aeroGlossColors = resolveFrutigerAeroGlossColors(cs, lp)
    val navShape = look.navIndicatorShape
    val spacingUnit = layout.spacingUnit
    val listSpacing = look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(
        shadowPolicy = look.shadowPolicy,
        cardElevation = look.cardElevation,
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = effectiveGlassEnabled,
    )
    val railContainerShape = RoundedCornerShape(layout.cornerLarge)
    val headerContainerShape = RoundedCornerShape(layout.cornerMedium)
    val compactPolicy = rememberShellCompactHeightPolicy(state)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_frutiger_aero_root"),
    ) {
        if (compactPolicy.useStartRail) {
            val railHorizontalPadding = (spacingUnit * 0.45f).coerceIn(4.dp, 6.dp)
            val railVerticalPadding = spacingUnit.coerceIn(6.dp, 10.dp)
            val railItemGap = (panelGap * 0.6f).coerceIn(4.dp, 8.dp)
            Column(
                modifier = Modifier
                    .safeStartRailPadding()
                    .padding(start = panelGap, top = panelGap, bottom = panelGap)
                    .width(rememberAdaptiveRailWidth(resolvePackRailBaseWidth(packGeometry)))
                    .fillMaxHeight()
                    .shadow(chromeElevation, railContainerShape)
                    .clip(railContainerShape)
                    .frutigerAeroGloss(
                        base = resolveFrutigerAeroChromeBase(cs.surfaceContainerHigh, 0.86f, effectiveGlassEnabled),
                        accent = aeroGlossColors.accent,
                        highlight = aeroGlossColors.highlight,
                        cornerRadius = layout.cornerLarge,
                        glassEnabled = effectiveGlassEnabled,
                        minRimRatio = look.chromeFloor,
                        highContrast = look.highContrast,
                    )
                    .testTag("shell_frutiger_aero_rail"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (compactPolicy.mergeHeaderIntoRail) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = railHorizontalPadding,
                                end = railHorizontalPadding,
                                top = railVerticalPadding,
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(railItemGap),
                    ) {
                        FrutigerAeroRailHeaderSection(
                            state = state,
                            iconTint = aeroColors.headerIconTint,
                        )
                        ThemedHorizontalDivider(
                            thickness = chromeRuleWidth,
                            color = aeroColors.railDividerColor,
                        )
                    }
                }
                val aeroRailItems = state.navLayout.wideItems.filterNot { it == NavDestination.MORE }
                val effectiveFontScale = currentEffectiveFontScale()
                val railLabelLineHeight = currentRailLabelLineHeight()
                ScrollableShellRail(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    applySystemBarPadding = false,
                    contentPadding = PaddingValues(
                        top = if (compactPolicy.mergeHeaderIntoRail) railItemGap else railVerticalPadding,
                        bottom = railVerticalPadding,
                        start = railHorizontalPadding,
                        end = railHorizontalPadding,
                    ),
                    baseGap = railItemGap,
                    itemCount = aeroRailItems.size,
                    baseItemHeight = 58.dp,
                    baseHeaderHeight = 48.dp,
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = effectiveFontScale,
                        labelLineHeight = railLabelLineHeight,
                    ),
                    minHeaderHeight = 48.dp,
                    labelLineHeight = railLabelLineHeight,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    overflowFadeColor = cs.surfaceContainerHigh,
                ) {
                    val isCompressed = fitMetrics.compressionPass >= 1
                    val startOrbSelected = state.isWideDestinationActive(NavDestination.MORE)
                    FrutigerAeroStartOrb(
                        selected = startOrbSelected,
                        glassEnabled = effectiveGlassEnabled,
                        rimWidth = chromeRuleWidth,
                        onClick = { state.onSelectDestination(NavDestination.MORE) },
                        modifier = Modifier.railItemModifier(
                            selected = startOrbSelected,
                            applyMinHeight = false,
                        ),
                        badgeCount = state.badgeCount(NavDestination.MORE),
                        highContrast = look.highContrast,
                        minRimRatio = look.chromeFloor,
                    )
                    aeroRailItems.forEach { dest ->
                        val active = state.isWideDestinationActive(dest)
                        val itemModifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .then(
                                if (active) {
                                    Modifier.frutigerAeroGloss(
                                        base = resolveFrutigerAeroChromeBase(cs.primaryContainer, 0.88f, effectiveGlassEnabled),
                                        accent = aeroGlossColors.accent,
                                        highlight = aeroGlossColors.highlight,
                                        cornerRadius = layout.navIndicatorRadius.topStart,
                                        glassEnabled = effectiveGlassEnabled,
                                        minRimRatio = look.chromeFloor,
                                        highContrast = look.highContrast,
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
                            .padding(vertical = 2.dp, horizontal = LocalLinkpointDensity.current.microSpacing)
                            .testTag("nav_tab_${dest.testTagKey}")
                        ShellVerticalRailItemContent(
                            destination = dest,
                            badgeCount = state.badgeCount(dest),
                            active = active,
                            isCompressed = isCompressed,
                            iconTint = if (active) aeroColors.activeTabForeground else aeroColors.inactiveTabForeground,
                            labelText = localizedTabLabel(dest, useRailLabel = true),
                            modifier = itemModifier,
                            iconSize = 18.dp,
                            labelColor = if (active) aeroColors.activeTabForeground else aeroColors.inactiveTabForeground,
                            labelFontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            uncompressedVerticalSpacing = 0.dp,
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
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .padding(
                            horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            vertical = if (compactPolicy.collapseHeaderToSingleLine || !state.isWide) 0.dp else 2.dp,
                        )
                        .testTag("shell_frutiger_aero_topbar"),
                ) {
                    ShellHeaderRow(
                        state = state,
                        titleStyle = MaterialTheme.typography.titleMedium,
                        titleFontWeight = FontWeight.SemiBold,
                        titleColor = aeroColors.headerTitleColor,
                        titleLetterSpacing = layout.headerLetterSpacing.sp,
                        subtitleColor = aeroColors.headerSubtitleColor,
                        collapseToSingleLine = compactPolicy.collapseHeaderToSingleLine || !state.isWide,
                        leadingContent = {
                            Icon(
                                imageVector = state.selectedDestination.icon,
                                contentDescription = null,
                                tint = aeroColors.headerIconTint,
                                modifier = Modifier
                                    .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                                    .size(18.dp),
                            )
                        },
                        modifier = Modifier
                            .clip(headerContainerShape)
                            .frutigerAeroGloss(
                                base = resolveFrutigerAeroChromeBase(cs.surfaceContainerHigh, 0.88f, effectiveGlassEnabled),
                                accent = aeroGlossColors.accent,
                                highlight = aeroGlossColors.highlight,
                                cornerRadius = layout.cornerMedium,
                                glassEnabled = effectiveGlassEnabled,
                                minRimRatio = look.chromeFloor,
                                highContrast = look.highContrast,
                            )
                            .padding(
                                start = LocalLinkpointDensity.current.screenPadding,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine || !state.isWide) 0.dp else 1.dp,
                                bottom = if (compactPolicy.collapseHeaderToSingleLine || !state.isWide) 0.dp else 1.dp,
                            ),
                    )
                }
            },
            bottomBar = {
                val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                    viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                )
                val bookDockWidthDp = if (!compactPolicy.useStartRail) bookLeadingPaneWidthDp else null
                val dockAvailableWidthDp = rememberFloatingDockAvailableWidthDp(
                    outerHorizontalMarginDp = panelGap,
                    bookDockWidthDp = bookDockWidthDp,
                    viewportWidthDp = state.viewportWidthDp,
                )
                val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
                    windowWidthDp = dockAvailableWidthDp,
                    fontScale = currentEffectiveFontScale(),
                )
                val aeroDockContent: @Composable () -> Unit = {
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
                            .padding(horizontal = panelGap, vertical = 1.dp)
                            .heightIn(min = dockBarHeight)
                            .shadow(chromeElevation, railContainerShape)
                            .clip(railContainerShape)
                            .frutigerAeroGloss(
                                base = resolveFrutigerAeroChromeBase(cs.surfaceContainerHigh, 0.88f, effectiveGlassEnabled),
                                accent = aeroGlossColors.accent,
                                highlight = aeroGlossColors.highlight,
                                cornerRadius = layout.cornerLarge,
                                glassEnabled = effectiveGlassEnabled,
                                minRimRatio = look.chromeFloor,
                                highContrast = look.highContrast,
                            )
                            .testTag("shell_frutiger_aero_dock"),
                    ) {
                        val compactTaskbarItems = state.navLayout.compactItems.filterNot { it == NavDestination.MORE }
                        AdaptiveCompactNavBar(
                            items = compactTaskbarItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            contentPadding = PaddingValues(
                                horizontal = LocalLinkpointDensity.current.compactSpacing,
                                vertical = 1.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 6.dp)),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 6.dp)),
                            verticalAlignment = Alignment.CenterVertically,
                            forceScroll = forceScrollBookDock,
                            availableWidthDp = dockAvailableWidthDp,
                            overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            leadingReservedWidthDp = 48.dp,
                            leadingContent = {
                                FrutigerAeroStartOrb(
                                    selected = state.navLayout.compactSelectionFor(state.selectedDestination) == NavDestination.MORE,
                                    glassEnabled = effectiveGlassEnabled,
                                    rimWidth = chromeRuleWidth,
                                    onClick = { state.onSelectDestination(NavDestination.MORE) },
                                    badgeCount = state.badgeCount(NavDestination.MORE),
                                    highContrast = look.highContrast,
                                    minRimRatio = look.chromeFloor,
                                )
                            },
                        ) { dest, itemModifier, isScrollable ->
                            val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                            Column(
                                modifier = itemModifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(navShape)
                                    .then(
                                        if (active) {
                                            Modifier.frutigerAeroGloss(
                                                base = resolveFrutigerAeroChromeBase(cs.primaryContainer, 0.86f, effectiveGlassEnabled),
                                                accent = aeroGlossColors.accent,
                                                highlight = aeroGlossColors.highlight,
                                                cornerRadius = layout.navIndicatorRadius.topStart,
                                                glassEnabled = effectiveGlassEnabled,
                                                minRimRatio = look.chromeFloor,
                                                highContrast = look.highContrast,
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
                                    .padding(vertical = 2.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                                    .testTag("nav_tab_${dest.testTagKey}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) aeroColors.activeTabForeground else aeroColors.inactiveTabForeground,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) aeroColors.activeTabForeground else aeroColors.inactiveTabForeground,
                                    maxLines = 1,
                                    softWrap = !isScrollable,
                                    overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                                Box(
                                    modifier = Modifier
                                        .width(if (active) 20.dp else 0.dp)
                                        .height(2.5.dp)
                                        .clip(look.badgeShape)
                                        .background(if (active) aeroColors.activeDockUnderlineColor else Color.Transparent),
                                )
                            }
                        }
                    }
                }
                if (bookLeadingPaneWidthDp != null) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        aeroDockContent()
                    }
                } else {
                    aeroDockContent()
                }
            },
            content = content,
        )
    }
}

@Composable
private fun FrutigerAeroRailHeaderSection(
    state: ShellChromeState,
    iconTint: Color,
) {
    ShellCompactRailHeaderSection(
        state = state,
        headerTestTag = "shell_frutiger_aero_rail_header",
        triggerTestTag = "shell_frutiger_aero_rail_actions_button",
        menuTestTag = "shell_frutiger_aero_rail_actions_menu",
        leadingContent = {
            Icon(
                imageVector = state.selectedDestination.icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        },
    )
}
