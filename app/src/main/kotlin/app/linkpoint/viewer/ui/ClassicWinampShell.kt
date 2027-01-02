package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.WinampEqMath
import app.linkpoint.viewer.ui.components.WinampEqVisualizer
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.fromLiveTelemetry
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.retroBevelChrome
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale

private val WINAMP_TITLEBAR_MIN_WINDOW_HEIGHT: Dp = 480.dp

/**
 * Shows the decorative grooved Winamp titlebar only on wide, non-world viewports with sufficient
 * vertical height (i.e. not compact height) where the bottom transport dock is absent.
 */
internal fun shouldShowWinampTitlebar(
    isWide: Boolean,
    isCompactHeight: Boolean,
    selectedDestination: NavDestination,
): Boolean = isWide &&
    !isCompactHeight &&
    selectedDestination != NavDestination.WORLD

/**
 * Convenience overload deriving compact height from an explicit [windowHeightDp] threshold.
 */
internal fun shouldShowWinampTitlebar(
    isWide: Boolean,
    windowHeightDp: Dp,
    selectedDestination: NavDestination,
): Boolean = shouldShowWinampTitlebar(
    isWide = isWide,
    isCompactHeight = windowHeightDp < WINAMP_TITLEBAR_MIN_WINDOW_HEIGHT,
    selectedDestination = selectedDestination,
)

/**
 * Resolves the leading header width reserved for [HeaderActionIcons] overflow budgeting:
 * `48.dp` when [ShellHeaderRow] renders a subscreen Back button, or [leadingEqReservedWidth]
 * on root destinations.
 */
internal fun resolveWinampHeaderReservedLeadingWidth(
    hasSubscreenHeader: Boolean,
    leadingEqReservedWidth: Dp,
): Dp = if (hasSubscreenHeader) 48.dp else leadingEqReservedWidth

/**
 * 13. Winamp Classic: brushed gunmetal 3D beveled chassis, miniature grooved titlebar,
 * sunken LED digital readout with live 8-band spectrum EQ visualizer, and beveled transport dock.
 */
@Composable
internal fun WinampClassicShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current || state.look.highContrast
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
    val showTitlebar = shouldShowWinampTitlebar(
        isWide = state.isWide,
        isCompactHeight = compactPolicy.isCompactHeight,
        selectedDestination = state.selectedDestination,
    )
    val showStartRail = compactPolicy.useStartRail
    val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
    val activeSafetyPillCount = if (compactPolicy.mergeHeaderIntoRail) {
        rememberActiveCompactRailSafetyPillCount(state)
    } else {
        0
    }
    val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    )
    val effectiveFontScale = currentEffectiveFontScale()
    val railLabelLineHeight = resolveUnscaledRailLabelLineHeightDp(MaterialTheme.typography.labelSmall.lineHeight)
    val railBudget = resolveWinampRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        fontScale = effectiveFontScale,
        labelLineHeight = railLabelLineHeight,
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surface)
            .testTag("shell_winamp_root"),
    ) {
        if (showStartRail) {
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surfaceContainerHigh)
                    .shadow(chromeElevation, RectangleShape)
                    .bevel3DFrame(sunken = false, doubleBevel = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
                    .testTag("shell_winamp_rail"),
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.microSpacing,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                    compressedVerticalPadding = 4.dp + LocalLinkpointDensity.current.microSpacing,
                    iconHeight = 16.dp,
                ),
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                labelLineHeight = railLabelLineHeight,
                overflowFadeColor = cs.surfaceContainerHigh,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                Text(
                    text = stringResource(R.string.shell_classic_app_playlist),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
                )
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isWideDestinationActive(dest)
                    WinampTransportTabButton(
                        destination = dest,
                        active = active,
                        badgeCount = state.badgeCount(dest),
                        onClick = { state.onSelectDestination(dest) },
                        useRailLabel = true,
                        isCompressed = isCompressed,
                        indicatorShape = navShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .shellChatDropTarget(state, dest, navShape),
                    )
                }
            }
            if (chromeBorder != null) {
                ThemedVerticalDivider(thickness = chromeRuleWidth)
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            hideBottomBarOnWide = true,
            hideBottomBarOnIme = true,
            hideTopBarWhenHeaderMerged = true,
            consumeStartInsetForRail = showStartRail,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .background(cs.surfaceContainerHigh)
                        .bevel3DFrame(sunken = false, doubleBevel = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
                        .testTag("shell_winamp_top_bar"),
                ) {
                    if (showTitlebar) {
                        // Miniature grooved Winamp titlebar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 22.dp)
                                .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp)
                                .testTag("shell_winamp_titlebar"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            val gripLineColor = if (highContrast) cs.primary else cs.primary.copy(alpha = 0.55f)
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                WinampGripLines(
                                    color = gripLineColor,
                                    highContrast = highContrast,
                                    modifier = Modifier.weight(1f).height(8.dp),
                                )
                                Text(
                                    text = stringResource(R.string.shell_classic_app_linkpoint_winamp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing),
                                )
                                WinampGripLines(
                                    color = gripLineColor,
                                    highContrast = highContrast,
                                    modifier = Modifier.weight(1f).height(8.dp),
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .testTag("shell_winamp_titlebar_controls")
                                    .clearAndSetSemantics {},
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                listOf("-", "^", "x").forEach { glyph ->
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 14.dp, minHeight = 14.dp)
                                            .background(cs.surface)
                                            .bevel3DFrame(sunken = false, doubleBevel = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
                                            .padding(horizontal = 2.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = glyph,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurface,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Sunken LED digital readout strip with responsive spectrum EQ visualizer
                    val locale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
                    val fallbackStatus = stringResource(R.string.shell_classic_winamp_status_online)
                    val resolvedSubtitle = state.subtitle.trim().ifBlank { fallbackStatus }.uppercase(locale)
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val compactStrip = shouldUseCompactStripLayout(maxWidth)
                        val eqBars = if (compactStrip) 4 else 8
                        val eqWidth = if (compactStrip) 24.dp else 52.dp
                        val eqEndPadding = if (compactStrip) 4.dp else 8.dp
                        val innerHorizontalPadding = if (compactStrip) 6.dp else 8.dp
                        val leadingEqReservedWidth = if (!state.isUltraCompactWidth) eqWidth + eqEndPadding else 0.dp
                        val reservedLeadingWidth = resolveWinampHeaderReservedLeadingWidth(
                            hasSubscreenHeader = state.subscreenHeader != null,
                            leadingEqReservedWidth = leadingEqReservedWidth,
                        )
                        ShellHeaderRow(
                            state = state,
                            titleText = state.title,
                            titleTransform = { it.uppercase(locale) },
                            subtitleText = resolvedSubtitle,
                            titleStyle = MaterialTheme.typography.labelMedium,
                            titleColor = cs.primary,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = state.layout.headerLetterSpacing.sp,
                            subtitleColor = lp.ok,
                            collapseToSingleLine = collapseHeader,
                            leadingContent =
                            if (!state.isUltraCompactWidth) {
                                {
                                    LiveWinampEqVisualizer(
                                        state = state,
                                        bars = eqBars,
                                        modifier = Modifier
                                            .width(eqWidth)
                                            .height(26.dp),
                                    )
                                    Spacer(Modifier.width(eqEndPadding))
                                }
                            } else {
                                null
                            },
                            trailingActions = {
                                HeaderActionIcons(
                                    state = state,
                                    reservedLeadingWidthDp = reservedLeadingWidth,
                                )
                            },
                            modifier = Modifier
                                .testTag("shell_winamp_led_strip")
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                                    vertical = if (collapseHeader) 0.dp else 2.dp,
                                )
                                .background(cs.background)
                                .bevel3DFrame(sunken = true, doubleBevel = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
                                .padding(
                                    start = innerHorizontalPadding,
                                    end = LocalLinkpointDensity.current.microSpacing,
                                ),
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerHigh,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    containerModifier = Modifier.bevel3DFrame(sunken = false, doubleBevel = false), // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
                    modifier = Modifier.testTag("shell_winamp_dock"),
                ) {
                    val dockAvailableWidthDp = LocalCompactNavBarAvailableWidth.current
                        ?: rememberCompactNavBarAvailableWidthDp()
                    val dockHorizontalPadding = (spacingUnit * 0.4f).coerceIn(
                        LocalLinkpointDensity.current.microSpacing,
                        LocalLinkpointDensity.current.compactSpacing,
                    )
                    val dockInterTabSpacing = (listSpacing * 0.4f).coerceIn(2.dp, 4.dp)
                    val dockItemCount = state.navLayout.compactItems.size.coerceAtLeast(1)
                    val equalSlotWidthDp = (
                        dockAvailableWidthDp - dockHorizontalPadding * 2 -
                            dockInterTabSpacing * (dockItemCount - 1)
                        ) / dockItemCount
                    val preferNonScrollWhenLabelsFit =
                        equalSlotWidthDp >= LocalLinkpointDensity.current.minTouchTarget
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = dockHorizontalPadding,
                            vertical = 1.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(dockInterTabSpacing),
                        scrollHorizontalArrangement = Arrangement.spacedBy(dockInterTabSpacing),
                        overflowFadeColor = cs.surfaceContainerHigh,
                        overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                        overflowTabHorizontalPadding = LocalLinkpointDensity.current.microSpacing,
                        preferNonScrollWhenLabelsFit = preferNonScrollWhenLabelsFit,
                    ) { dest, itemModifier, isScrollable ->
                        WinampTransportTabButton(
                            destination = dest,
                            active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest,
                            badgeCount = state.badgeCount(dest),
                            onClick = { state.onSelectDestination(dest) },
                            isScrollable = isScrollable,
                            indicatorShape = navShape,
                            modifier = itemModifier,
                        )
                    }
                }
            },
            content = content,
        )
    }
}

@Composable
private fun LiveWinampEqVisualizer(
    state: ShellChromeState,
    bars: Int,
    modifier: Modifier = Modifier,
) {
    val parcelAudio by state.host.parcelAudio.state.collectAsStateWithLifecycle()
    val audioSettings by state.host.audioSettings.collectAsStateWithLifecycle()
    val connectionState by state.host.session.state.collectAsStateWithLifecycle()
    val telemetry = state.telemetry
    val liveFps = if (telemetry != null) {
        telemetry.fps
    } else {
        val fpsFlow = remember(state.host) {
            state.host.latestWorldStats
                .map { stats -> stats.fps.takeIf { it > 0 } }
                .distinctUntilChanged()
        }
        val collectedFps by fpsFlow.collectAsStateWithLifecycle(
            initialValue = null,
        )
        collectedFps
    }
    val eqTelemetry = remember(parcelAudio, audioSettings, connectionState, liveFps, bars) {
        WinampEqMath.fromLiveTelemetry(
            parcelAudio = parcelAudio,
            audioSettings = audioSettings,
            connectionState = connectionState,
            fps = liveFps,
            bars = bars,
        )
    }
    WinampEqVisualizer(
        modifier = modifier,
        active = eqTelemetry.active,
        bars = bars,
        levels = eqTelemetry.levels,
    )
}

@Composable
private fun WinampGripLines(
    color: Color,
    modifier: Modifier = Modifier,
    highContrast: Boolean = false,
) {
    val secondaryColor = if (highContrast) color else color.copy(alpha = color.alpha * 0.65f)
    Canvas(modifier = modifier.clearAndSetSemantics {}) {
        if (size.width <= 0f) return@Canvas
        val y1 = size.height * 0.25f
        val y2 = size.height * 0.75f
        val strokeWidth = if (highContrast) 1.5.dp.toPx() else 1.dp.toPx()
        drawLine(color, Offset(0f, y1), Offset(size.width, y1), strokeWidth = strokeWidth)
        drawLine(secondaryColor, Offset(0f, y2), Offset(size.width, y2), strokeWidth = strokeWidth)
    }
}

@Composable
private fun WinampTransportTabButton(
    destination: NavDestination,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeCount: Int = 0,
    useRailLabel: Boolean = false,
    isScrollable: Boolean = false,
    isCompressed: Boolean = false,
    indicatorShape: Shape = LocalLinkpointLook.current.navIndicatorShape,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val tabInteractionSource = remember(destination) { MutableInteractionSource() }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(indicatorShape)
            .background(if (active) cs.background else cs.surfaceContainer)
            .shellTabSelectable(
                selected = active,
                shape = indicatorShape,
                onClick = onClick,
                interactionSource = tabInteractionSource,
            )
            .retroBevelChrome(
                look = look,
                polarity = rememberRetroBevelPolarity(
                    look = look,
                    interactionSource = tabInteractionSource,
                    selectedOrChecked = active,
                ),
            )
            .padding(horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else LocalLinkpointDensity.current.microSpacing, vertical = if (isCompressed) 2.dp else 3.dp)
            .testTag("nav_tab_${destination.testTagKey}"),
        contentAlignment = Alignment.Center,
    ) {
        // Miniature Winamp LED power pip at top-left
        val unlitColor = if (highContrast) cs.outline else cs.outlineVariant.copy(alpha = 0.35f)
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 3.dp, top = 1.dp)
                .size(width = 7.dp, height = 3.dp)
                .background(if (active) lp.ok else unlitColor)
                .testTag("winamp_tab_pip_${destination.testTagKey}"),
        )
        ShellVerticalRailItemContent(
            destination = destination,
            badgeCount = badgeCount,
            active = active,
            isCompressed = isCompressed,
            iconTint = if (active) cs.primary else cs.onSurfaceVariant,
            labelText = localizedTabLabel(destination, ShellTabLabelCasing.UPPERCASE, useRailLabel = useRailLabel),
            modifier = Modifier
                .padding(top = if (isCompressed) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.compactSpacing)
                .testTag("winamp_tab_content_${destination.testTagKey}"),
            iconSize = 16.dp,
            labelColor = if (active) cs.primary else cs.onSurfaceVariant,
            labelFontWeight = FontWeight.Bold,
            labelMaxLines = if (useRailLabel) 2 else 1,
            labelSoftWrap = useRailLabel || !isScrollable,
        )
    }
}
