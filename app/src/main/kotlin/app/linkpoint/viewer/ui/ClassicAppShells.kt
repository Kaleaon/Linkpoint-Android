package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.FrutigerAeroGlossWeights
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.RetroBevelPolarity
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.WinampEqMath
import app.linkpoint.viewer.ui.components.WinampEqVisualizer
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossWeights
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.themedInteractiveState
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
    isDesktopMode: Boolean = false,
): Boolean = isWide &&
    !isCompactHeight &&
    (isDesktopMode || selectedDestination != NavDestination.WORLD)

/**
 * Convenience overload deriving compact height from an explicit [windowHeightDp] threshold.
 */
internal fun shouldShowWinampTitlebar(
    isWide: Boolean,
    windowHeightDp: Dp,
    selectedDestination: NavDestination,
    isDesktopMode: Boolean = false,
): Boolean = shouldShowWinampTitlebar(
    isWide = isWide,
    isCompactHeight = windowHeightDp < WINAMP_TITLEBAR_MIN_WINDOW_HEIGHT,
    selectedDestination = selectedDestination,
    isDesktopMode = isDesktopMode,
)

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
    val showTitlebar = shouldShowWinampTitlebar(
        isWide = state.isWide,
        isCompactHeight = compactPolicy.isCompactHeight,
        selectedDestination = state.selectedDestination,
        isDesktopMode = state.isDesktopMode,
    )
    val showStartRail = compactPolicy.useStartRail && !state.isDesktopMode
    val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
    val railBudget = resolveWinampRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        fontScale = currentEffectiveFontScale(),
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
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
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
                    val active = state.isDestinationActive(dest)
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
            hideBottomBarOnWide = !state.isDesktopMode,
            hideBottomBarOnIme = !state.isDesktopMode,
            hideTopBarWhenHeaderMerged = !state.isDesktopMode,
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
                            WinampGripLines(
                                color = cs.primary.copy(alpha = 0.55f),
                                modifier = Modifier.weight(1f).height(8.dp),
                            )
                            Text(
                                text = stringResource(R.string.shell_classic_app_linkpoint_winamp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            WinampGripLines(
                                color = cs.primary.copy(alpha = 0.55f),
                                modifier = Modifier.weight(1f).height(8.dp),
                            )
                            Row(
                                modifier = Modifier.clearAndSetSemantics {},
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
                        ShellHeaderRow(
                            state = state,
                            titleText = state.title.uppercase(locale),
                            subtitleText = resolvedSubtitle,
                            titleStyle = MaterialTheme.typography.labelMedium,
                            titleColor = cs.primary,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = state.layout.headerLetterSpacing.sp,
                            subtitleColor = lp.ok,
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
                                    showBalance = !state.isDesktopMode,
                                    showAppearance = !state.isDesktopMode,
                                    reservedLeadingWidthDp = leadingEqReservedWidth,
                                )
                            },
                            modifier = Modifier
                                .testTag("shell_winamp_led_strip")
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                                    vertical = if (compactPolicy.collapseHeaderToSingleLine || state.isDesktopMode) 0.dp else 2.dp,
                                )
                                .background(cs.background)
                                .bevel3DFrame(sunken = true, doubleBevel = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
                                .padding(
                                    start = innerHorizontalPadding,
                                    end = LocalLinkpointDensity.current.microSpacing,
                                ),
                        )
                    }

                    if (state.isDesktopMode) {
                        val winampMenuHeight = app.linkpoint.viewer.theme.LookResolver.resolveDesktopMenuBarChrome(
                            desktopAdaptation = state.look.desktopAdaptation,
                            isSharpBevel = true,
                        ).height
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val menuBarWidth = maxWidth
                            Row(
                                modifier = Modifier
                                    .testTag("shell_winamp_desktop_menu_bar")
                                    .fillMaxWidth()
                                    .heightIn(min = winampMenuHeight)
                                    .background(cs.surfaceContainer)
                                    .bevel3DFrame(sunken = false, doubleBevel = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
                                    .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                DesktopMenuButtonsRow(
                                    desktopChrome = state.desktopChrome,
                                    isDesktopFloatersMode = state.splitMode == SplitCockpitMode.DESKTOP_FLOATERS,
                                    surfaceBackground = cs.surfaceContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                DesktopMenuTelemetryStrip(
                                    state = state,
                                    surfaceBackground = cs.surfaceContainer,
                                    menuBarWidth = menuBarWidth,
                                )
                            }
                        }
                    }
                }
            },
            bottomBar = {
                if (state.isDesktopMode) {
                    DesktopTaskbar(state = state)
                } else {
                    ShellBottomBarContainer(
                        minHeight = dockBarHeight,
                        color = cs.surfaceContainerHigh,
                        tonalElevation = chromeElevation,
                        shadowElevation = chromeElevation,
                        containerModifier = Modifier.bevel3DFrame(sunken = false, doubleBevel = false), // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
                        modifier = Modifier.testTag("shell_winamp_dock"),
                    ) {
                        AdaptiveCompactNavBar(
                            items = state.navLayout.compactItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            contentPadding = PaddingValues(
                                horizontal = (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                vertical = 1.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 4.dp)),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 4.dp)),
                            overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                            overflowTabHorizontalPadding = LocalLinkpointDensity.current.microSpacing,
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
    val liveFps = if (state.telemetry != null) {
        state.telemetry.fps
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
) {
    Canvas(modifier = modifier.clearAndSetSemantics {}) {
        val y1 = size.height * 0.25f
        val y2 = size.height * 0.75f
        drawLine(color, Offset(0f, y1), Offset(size.width, y1), strokeWidth = 1.dp.toPx())
        drawLine(color.copy(alpha = color.alpha * 0.65f), Offset(0f, y2), Offset(size.width, y2), strokeWidth = 1.dp.toPx())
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
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(indicatorShape)
            .background(if (active) cs.background else cs.surfaceContainer)
            .bevel3DFrame(sunken = active, doubleBevel = false) // guardrail-allow-raw-bevel3d: WinampClassicShell 1.25dp single bevel
            .shellTabSelectable(selected = active, shape = indicatorShape, onClick = onClick)
            .padding(horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else LocalLinkpointDensity.current.microSpacing, vertical = if (isCompressed) 2.dp else 3.dp)
            .testTag("nav_tab_${destination.testTagKey}"),
        contentAlignment = Alignment.Center,
    ) {
        // Miniature Winamp LED power pip at top-left
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 3.dp, top = 1.dp)
                .size(width = 7.dp, height = 3.dp)
                .background(if (active) lp.ok else cs.outlineVariant.copy(alpha = 0.35f))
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

/**
 * 14. Windows 95 / 98 Classic: authentic chiseled 3D beveled desktop window frame,
 * vibrant royal titlebar, and iconic bottom Start taskbar with sunken active window tabs.
 */
@Composable
internal fun Win95ClassicShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val showCompactRail = compactPolicy.isCompactHeight && compactPolicy.useStartRail && !state.isDesktopMode

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surface)
            .testTag("shell_win95_root"),
    ) {
        if (showCompactRail) {
            val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
            val railDividerThickness = resolveShellRuleWidth(state.layout.borderWidth, fallback = 1.dp)
            val railBudget = resolveShellRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = railDividerThickness,
            )
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surface)
                    .shadow(chromeElevation, RectangleShape)
                    .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED)
                    .testTag("shell_win95_compact_rail"),
                contentPadding = LocalLinkpointDensity.current.compactContentPadding,
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 48.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                overflowFadeColor = cs.surface,
            ) {
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = railDividerThickness)
                }
                val isCompressed = fitMetrics.compressionPass > 0
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    val tabInteractionSource = remember(dest) { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp)
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .background(if (active) cs.surfaceContainerHigh else cs.surface)
                            .retroBevelChrome(
                                look = state.look,
                                polarity = rememberRetroBevelPolarity(
                                    look = state.look,
                                    interactionSource = tabInteractionSource,
                                    selectedOrChecked = active,
                                ),
                            )
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                                interactionSource = tabInteractionSource,
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        ShellBadgedTabIcon(
                            destination = dest,
                            badgeCount = state.badgeCount(dest),
                            tint = if (active) cs.primary else cs.onSurface,
                            iconSize = 16.dp,
                            active = active,
                        )
                        Text(
                            text = localizedTabLabel(dest, useRailLabel = true),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = cs.onSurface,
                            softWrap = true,
                            maxLines = if (isCompressed) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            hideBottomBarOnWide = false,
            hideBottomBarOnIme = !state.isDesktopMode,
            hideTopBarWhenHeaderMerged = !state.isDesktopMode,
            consumeStartInsetForRail = showCompactRail,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .background(cs.surface)
                        .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED)
                        .testTag("shell_win95_top_bar"),
                ) {
                    if (compactPolicy.collapseHeaderToSingleLine) {
                        ShellHeaderRow(
                            state = state,
                            titleText = stringResource(R.string.shell_classic_app_linkpoint, state.title),
                            titleStyle = MaterialTheme.typography.titleSmall,
                            titleFontWeight = FontWeight.Bold,
                            titleColor = cs.onPrimary,
                            leadingContent = {
                                Box(
                                    modifier = Modifier
                                        .padding(end = LocalLinkpointDensity.current.compactSpacing)
                                        .size(18.dp)
                                        .background(cs.surface)
                                        .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED, doubleBevel = false)
                                        .testTag("shell_win95_titlebar_icon"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(state.selectedDestination.icon, null, Modifier.size(12.dp), tint = cs.primary)
                                }
                            },
                            trailingActions = {
                                Row(
                                    modifier = Modifier
                                        .testTag("shell_win95_compact_action_tray")
                                        .background(cs.surface)
                                        .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED)
                                        .padding(horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CompositionLocalProvider(LocalContentColor provides cs.onSurface) {
                                        HeaderActionIcons(state)
                                    }
                                }
                            },
                            modifier = Modifier
                                .padding(3.dp)
                                .background(Brush.horizontalGradient(listOf(cs.primary, cs.primary.copy(alpha = 0.85f))))
                                .padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding, end = LocalLinkpointDensity.current.microSpacing),
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxWidth().heightIn(min = packGeometry.toolbarHeightDp.dp)) {
                            // Iconic Win95 vibrant titlebar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(3.dp)
                                    .background(Brush.horizontalGradient(listOf(cs.primary, cs.primary.copy(alpha = 0.85f))))
                                    .padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding, end = LocalLinkpointDensity.current.microSpacing, top = 3.dp, bottom = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .background(cs.surface)
                                        .retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED, doubleBevel = false)
                                        .testTag("shell_win95_titlebar_icon"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(state.selectedDestination.icon, null, Modifier.size(12.dp), tint = cs.primary)
                                }
                                Column(Modifier.weight(1f)) {
                                    ShellTitleHeading(
                                        text = stringResource(R.string.shell_classic_app_linkpoint, state.title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = cs.onPrimary,
                                    )
                                    if (state.subtitle.isNotBlank()) {
                                        Text(
                                            text = state.subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            // Classic beveled interactive menu bar strip directly beneath titlebar
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val menuBarWidth = maxWidth
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(cs.surface)
                                        .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = if (state.isDesktopMode) Arrangement.spacedBy(state.look.densityTokens.listSpacing) else Arrangement.SpaceBetween,
                                ) {
                                    if (state.isDesktopMode) {
                                        DesktopMenuButtonsRow(
                                            desktopChrome = state.desktopChrome,
                                            isDesktopFloatersMode = state.splitMode == SplitCockpitMode.DESKTOP_FLOATERS,
                                            surfaceBackground = cs.surface,
                                            modifier = Modifier.weight(1f).heightIn(min = 28.dp),
                                        )
                                        DesktopMenuTelemetryStrip(
                                            state = state,
                                            surfaceBackground = cs.surface,
                                            menuBarWidth = menuBarWidth,
                                        )
                                    } else {
                                        Win95MenuBarStrip(
                                            state = state,
                                            itemSpacing = (panelGap * 0.5f).coerceIn(2.dp, 6.dp),
                                            modifier = Modifier.weight(1f),
                                        )
                                        HeaderActionIcons(state)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            bottomBar = if (showCompactRail) {
                null
            } else {
                {
                    if (state.isDesktopMode) {
                        DesktopTaskbar(state = state)
                    } else {
                        ShellBottomBarContainer(
                            minHeight = dockBarHeight,
                            color = cs.surface,
                            border = null,
                            tonalElevation = chromeElevation,
                            shadowElevation = chromeElevation,
                            containerModifier = Modifier.retroBevelChrome(look = state.look, polarity = RetroBevelPolarity.RAISED),
                            modifier = Modifier.testTag("shell_win95_taskbar"),
                        ) {
                            val taskbarItems =
                                (if (state.isWide) state.navLayout.wideItems else state.navLayout.compactItems)
                                    .filterNot { it == NavDestination.MORE }
                            val selectedTaskbarItem =
                                if (state.isWide) {
                                    state.selectedDestination
                                } else {
                                    state.navLayout.compactSelectionFor(state.selectedDestination)
                                }
                            val win95Density = LocalDensity.current
                            val win95StartLabel = stringResource(R.string.shell_classic_start)
                            val win95TabLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                            val win95StartTextMeasurer = rememberTextMeasurer()
                            val win95StartTextWidthPx = remember(win95StartLabel, win95TabLabelStyle, win95StartTextMeasurer) {
                                win95StartTextMeasurer.measure(
                                    text = win95StartLabel,
                                    style = win95TabLabelStyle,
                                    maxLines = 1,
                                    softWrap = false,
                                ).size.width
                            }
                            val win95StartReservedWidthDp = (
                                with(win95Density) { win95StartTextWidthPx.toDp() } +
                                    14.dp +
                                    LocalLinkpointLook.current.densityTokens.microSpacing +
                                    LocalLinkpointDensity.current.compactSpacing * 2 +
                                    4.dp
                                ).coerceAtLeast(48.dp)
                            AdaptiveCompactNavBar(
                                items = taskbarItems,
                                selectedItem = selectedTaskbarItem,
                                forceScroll = state.isWide,
                                contentPadding = PaddingValues(
                                    horizontal = (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                    vertical = (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                ),
                                horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 4.dp)),
                                scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.4f).coerceIn(2.dp, 4.dp)),
                                verticalAlignment = Alignment.CenterVertically,
                                overflowLabelStyle = win95TabLabelStyle,
                                leadingReservedWidthDp = win95StartReservedWidthDp,
                                leadingContent = {
                                    // Classic Start button opening More hub
                                    val startSelected =
                                        if (state.isWide) {
                                            state.isDestinationActive(NavDestination.MORE)
                                        } else {
                                            state.navLayout.compactSelectionFor(state.selectedDestination) == NavDestination.MORE
                                        }
                                    val startInteractionSource = remember { MutableInteractionSource() }
                                    val startBevelPolarity = rememberRetroBevelPolarity(
                                        look = state.look,
                                        interactionSource = startInteractionSource,
                                        selectedOrChecked = startSelected,
                                    )
                                    Row(
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .clip(navShape)
                                            .background(cs.surface)
                                            .retroBevelChrome(look = state.look, polarity = startBevelPolarity)
                                            .semantics { selected = startSelected }
                                            .themedInteractiveState(
                                                interactionSource = startInteractionSource,
                                                enabled = true,
                                                shape = navShape,
                                                pointerIcon = PointerIcon.Hand,
                                                drawBorder = false,
                                            )
                                            .shellTabFocusRing(startInteractionSource, navShape)
                                            .audioClickable(
                                                interactionSource = startInteractionSource,
                                                indication = ripple(),
                                                role = Role.Button,
                                                sound = null,
                                            ) { state.onSelectDestination(NavDestination.MORE) }
                                            .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                                            .testTag("win95_start_button"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Nav.TilesGrid,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = stringResource(R.string.shell_classic_start),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                            ) { dest, itemModifier, isScrollable ->
                                val active =
                                    if (state.isWide) {
                                        state.isDestinationActive(dest)
                                    } else {
                                        state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                    }
                                val tabInteractionSource = remember(dest) { MutableInteractionSource() }
                                val tabModifier = itemModifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(navShape)
                                    .background(if (active) cs.surfaceContainerHigh else cs.surface)
                                    .retroBevelChrome(
                                        look = state.look,
                                        polarity = rememberRetroBevelPolarity(
                                            look = state.look,
                                            interactionSource = tabInteractionSource,
                                            selectedOrChecked = active,
                                        ),
                                    )
                                    .shellTabSelectable(
                                        selected = active,
                                        shape = navShape,
                                        onClick = { state.onSelectDestination(dest) },
                                        interactionSource = tabInteractionSource,
                                    )
                                    .shellChatDropTarget(state, dest, navShape)
                                    .padding(horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp, vertical = LocalLinkpointDensity.current.microSpacing)
                                    .testTag("nav_tab_${dest.testTagKey}")
                                if (state.isWide) {
                                    Row(
                                        modifier = tabModifier.railTabFullLabelSemantics(destination = dest),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                    ) {
                                        ShellBadgedTabIcon(
                                            destination = dest,
                                            badgeCount = state.badgeCount(dest),
                                            tint = if (active) cs.primary else cs.onSurface,
                                            iconSize = 16.dp,
                                            active = active,
                                        )
                                        Text(
                                            text = localizedTabLabel(dest, useRailLabel = true),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    Column(
                                        modifier = tabModifier,
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        ShellBadgedTabIcon(
                                            destination = dest,
                                            badgeCount = state.badgeCount(dest),
                                            tint = if (active) cs.primary else cs.onSurface,
                                            iconSize = 16.dp,
                                            active = active,
                                        )
                                        Text(
                                            text = localizedTabLabel(dest),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            softWrap = !isScrollable,
                                            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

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
    val orbCoreColor = resolveFrutigerAeroChromeBase(
        color = if (selected) colorScheme.primary else colorScheme.primaryContainer,
        glassAlpha = if (selected) 0.96f else 0.90f,
        glassEnabled = effectiveGlassEnabled,
    )
    val orbGlowColor = if (selected) colorScheme.primary else colorScheme.tertiary
    val glossWeights = resolveFrutigerAeroGlossWeights(
        base = orbCoreColor,
        accent = orbGlowColor,
        glassEnabled = effectiveGlassEnabled,
        minRimRatio = minRimRatio,
        highContrast = highContrast,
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
    }
}

private enum class Win95MenuSection(
    val testTagKey: String,
    @param:androidx.annotation.StringRes val labelRes: Int,
) {
    FILE("file", R.string.shell_classic_menu_file),
    VIEW("view", R.string.shell_classic_menu_view),
    WORLD("world", R.string.shell_classic_menu_world),
    HELP("help", R.string.shell_classic_menu_help),
}

@Composable
private fun Win95MenuBarStrip(
    state: ShellChromeState,
    itemSpacing: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var openMenu by remember { mutableStateOf<Win95MenuSection?>(null) }

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .testTag("win95_menu_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        Win95MenuSection.entries.forEach { section ->
            val expanded = openMenu == section
            val interactionSource = remember { MutableInteractionSource() }
            val label = stringResource(section.labelRes)
            Box {
                app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger(
                    label = label,
                    expanded = expanded,
                    onClick = { openMenu = if (expanded) null else section },
                    emphasized = expanded,
                    minWidth = 48.dp,
                    minHeight = 48.dp,
                    shape = RectangleShape,
                    containerColor = if (expanded) cs.surfaceContainerHigh else cs.surface,
                    contentColor = cs.onSurface,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                    frameModifier = Modifier.retroBevelChrome(
                        look = state.look,
                        polarity = rememberRetroBevelPolarity(
                            look = state.look,
                            interactionSource = interactionSource,
                            selectedOrChecked = expanded,
                        ),
                    ),
                    interactionSource = interactionSource,
                    labelStyle = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .linkpointBringIntoViewOnFocus()
                        .testTag("win95_menu_${section.testTagKey}"),
                )

                ThemedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { openMenu = null },
                    shape = RectangleShape,
                    containerColor = cs.surface,
                    modifier = Modifier.testTag("win95_menu_${section.testTagKey}_dropdown"),
                ) {
                    when (section) {
                        Win95MenuSection.FILE -> {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.shell_classic_menu_balance)) },
                                onClick = {
                                    openMenu = null
                                    state.onOpenBalance()
                                },
                                modifier = Modifier.testTag("win95_menu_item_balance"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.shell_root_my_profile)) },
                                onClick = {
                                    openMenu = null
                                    state.onOpenMyProfile()
                                },
                                modifier = Modifier.testTag("win95_menu_item_profile"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.shell_root_log_out)) },
                                onClick = {
                                    openMenu = null
                                    state.onLogout()
                                },
                                modifier = Modifier.testTag("win95_menu_item_logout"),
                            )
                        }

                        Win95MenuSection.VIEW -> {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.settings_panel_category_appearance)) },
                                onClick = {
                                    openMenu = null
                                    state.onOpenAppearance()
                                },
                                modifier = Modifier.testTag("win95_menu_item_appearance"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_chat)) },
                                selected = state.isDestinationActive(NavDestination.CHAT),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.CHAT)
                                },
                                modifier = Modifier.testTag("win95_menu_item_chat"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_inventory)) },
                                selected = state.isDestinationActive(NavDestination.INVENTORY),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.INVENTORY)
                                },
                                modifier = Modifier.testTag("win95_menu_item_inventory"),
                            )
                        }

                        Win95MenuSection.WORLD -> {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_world_rail)) },
                                selected = state.isDestinationActive(NavDestination.WORLD),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.WORLD)
                                },
                                modifier = Modifier.testTag("win95_menu_item_world"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_map)) },
                                selected = state.isDestinationActive(NavDestination.MAP),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.MAP)
                                },
                                modifier = Modifier.testTag("win95_menu_item_map"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_radar)) },
                                selected = state.isDestinationActive(NavDestination.RADAR),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.RADAR)
                                },
                                modifier = Modifier.testTag("win95_menu_item_radar"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.tab_friends)) },
                                selected = state.isDestinationActive(NavDestination.FRIENDS),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.FRIENDS)
                                },
                                modifier = Modifier.testTag("win95_menu_item_friends"),
                            )
                        }

                        Win95MenuSection.HELP -> {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.shell_classic_menu_more_hub)) },
                                selected = state.isDestinationActive(NavDestination.MORE),
                                playInteractionSound = false,
                                onClick = {
                                    openMenu = null
                                    state.onSelectDestination(NavDestination.MORE)
                                },
                                modifier = Modifier.testTag("win95_menu_item_more"),
                            )
                        }
                    }
                }
            }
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
                    minHeaderHeight = 48.dp,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    overflowFadeColor = cs.surfaceContainerHigh,
                ) {
                    val isCompressed = fitMetrics.compressionPass >= 1
                    val startOrbSelected = state.isDestinationActive(NavDestination.MORE)
                    FrutigerAeroStartOrb(
                        selected = startOrbSelected,
                        glassEnabled = effectiveGlassEnabled,
                        rimWidth = chromeRuleWidth,
                        onClick = { state.onSelectDestination(NavDestination.MORE) },
                        modifier = Modifier.railItemModifier(
                            selected = startOrbSelected,
                            applyMinHeight = false,
                        ),
                        highContrast = look.highContrast,
                        minRimRatio = look.chromeFloor,
                    )
                    aeroRailItems.forEach { dest ->
                        val active = state.isDestinationActive(dest)
                        val itemModifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .then(
                                if (active) {
                                    Modifier.frutigerAeroGloss(
                                        base = resolveFrutigerAeroChromeBase(cs.primaryContainer, 0.88f, effectiveGlassEnabled), // guardrail-allow-container-alpha: near-opaque HUD overlay chrome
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
                val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
                    windowWidthDp = bookDockWidthDp,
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
                            availableWidthDp = bookDockWidthDp,
                            overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            leadingReservedWidthDp = 48.dp,
                            leadingContent = {
                                FrutigerAeroStartOrb(
                                    selected = state.navLayout.compactSelectionFor(state.selectedDestination) == NavDestination.MORE,
                                    glassEnabled = effectiveGlassEnabled,
                                    rimWidth = chromeRuleWidth,
                                    onClick = { state.onSelectDestination(NavDestination.MORE) },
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
                                                base = resolveFrutigerAeroChromeBase(cs.primaryContainer, 0.86f, effectiveGlassEnabled), // guardrail-allow-container-alpha: near-opaque HUD overlay chrome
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

/**
 * 16. PSP XMB (Cross Media Bar): serene animated silk wave ribbons drifting behind an
 * unboxed floating horizontal category crossbar with glowing active focus halo.
 */
@Composable
internal fun PspXmbShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = state.layout
    val glassEnabled = LocalGlassEffectsEnabled.current
    val chromeColors = resolvePspXmbChromeColors(
        look = state.look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
    )
    val navShape = state.look.navIndicatorShape
    val spacingUnit = layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(layout.borderWidth, fallback = 0.75.dp)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val activeHaloShape = RoundedCornerShape(layout.cornerLarge)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val isTabletopPosture = LocalWindowPosture.current.isTabletop ||
        LocalWindowPosture.current.kind == DevicePostureKind.TABLETOP
    val renderedNavChromeMode = state.renderedNavChromeMode ?: resolveRenderedNavChromeMode(
        effectiveNavChrome = NavChrome.PSP_XMB,
        useStartRail = compactPolicy.useStartRail,
        isUltraCompact = state.isUltraCompact,
        suppressPspPivotStrip = compactPolicy.collapseHeaderToSingleLine || isTabletopPosture,
    )
    val railBaseGap = panelGap.coerceIn(6.dp, 12.dp)
    val railBudget = resolveCompactDockRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_psp_xmb_root"),
    ) {
        // Serene PSP XMB undulating silk wave ribbon atmosphere (paused behind the 3D world viewport)
        XmbSilkWaveBackdrop(animate = glassEnabled && state.selectedDestination != NavDestination.WORLD)

        Row(modifier = Modifier.fillMaxSize()) {
            if (renderedNavChromeMode == RenderedNavChromeMode.START_RAIL) {
                DecoratedScrollableShellRail(
                    color = cs.surfaceContainerLow,
                    contentColor = chromeColors.primaryForeground,
                    baseWidth = resolvePackRailBaseWidth(packGeometry),
                    border = chromeBorder,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    applySurfaceTreatment = true,
                    glassAlpha = 0.82f,
                    modifier = Modifier.testTag("shell_psp_xmb_rail"),
                    contentPadding = PaddingValues(
                        vertical = LocalLinkpointDensity.current.screenPadding,
                        horizontal = LocalLinkpointDensity.current.compactSpacing,
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    baseGap = railBaseGap,
                    itemCount = state.navLayout.wideItems.size,
                    baseItemHeight = 71.dp,
                    baseHeaderHeight = railBudget.baseHeaderHeight,
                    primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                    minHeaderHeight = railBudget.minHeaderHeight,
                    secondaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                    extraFixedHeight = railBudget.extraFixedHeight,
                ) {
                    val isCompressed = fitMetrics.compressionPass > 0
                    if (compactPolicy.mergeHeaderIntoRail) {
                        ShellCompactRailHeaderSection(state = state)
                        ThemedHorizontalDivider(thickness = chromeRuleWidth, color = chromeColors.primaryForeground.copy(alpha = 0.16f))
                    }
                    state.navLayout.wideItems.forEach { dest ->
                        val active = state.isDestinationActive(dest)
                        val tabLabel = localizedTabLabel(dest, useRailLabel = true)
                        val itemModifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp)
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .padding(vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing, horizontal = if (isCompressed) 2.dp else 0.dp)
                            .testTag("nav_tab_${dest.testTagKey}")
                        ShellVerticalRailItemColumn(
                            isCompressed = isCompressed,
                            modifier = itemModifier,
                            icon = {
                                Box(
                                    modifier = Modifier
                                        .size(
                                            if (isCompressed) {
                                                if (active) 24.dp else 20.dp
                                            } else {
                                                if (active) 32.dp else 24.dp
                                            },
                                        )
                                        .clip(activeHaloShape)
                                        .background(if (active) cs.primary.copy(alpha = 0.24f) else Color.Transparent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = state.badgeCount(dest),
                                        tint = if (active) chromeColors.accentForeground else chromeColors.secondaryForeground,
                                        modifier = Modifier.testTag("nav_tab_icon_${dest.testTagKey}"),
                                        iconSize = if (isCompressed) {
                                            if (active) 18.dp else 16.dp
                                        } else {
                                            if (active) 24.dp else 19.dp
                                        },
                                        active = active,
                                    )
                                }
                            },
                            label = {
                                Text(
                                    text = tabLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                    color = if (active) chromeColors.primaryForeground else chromeColors.secondaryForeground,
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = if (isCompressed) 1 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("nav_tab_label_${dest.testTagKey}"),
                                )
                            },
                        )
                    }
                }
            }

            ShellScaffoldFrame(
                state = state,
                modifier = Modifier.weight(1f),
                containerColor = Color.Transparent,
                topBar = {
                    val collapseHeader = rememberShouldCollapseShellHeader(compactPolicy, state)
                    val xmbHeaderHorizontalPadding = (spacingUnit * 1.5f).coerceIn(10.dp, 16.dp)
                    ShellTopBarFrame(
                        host = state.host,
                        applySurfaceTreatment = true,
                        containerColor = cs.surfaceContainerLow,
                        contentColor = chromeColors.primaryForeground,
                        border = chromeBorder,
                        tonalElevation = chromeElevation,
                        shadowElevation = chromeElevation,
                        glassAlpha = 0.82f,
                        modifier = Modifier.padding(
                            horizontal = xmbHeaderHorizontalPadding,
                            vertical = if (collapseHeader) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                        ),
                    ) {
                        ShellHeaderWithBottomRule(
                            overlayRule = compactPolicy.collapseHeaderToSingleLine,
                            rule = {
                                if (renderedNavChromeMode == RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT) {
                                    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                                        viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                                    )
                                    val xmbPivotMaxWidthDp = bookLeadingPaneWidthDp?.let {
                                        (it - xmbHeaderHorizontalPadding).coerceAtLeast(0.dp)
                                    }
                                    val xmbPivotStripContent: @Composable () -> Unit = {
                                        Column(
                                            modifier = Modifier
                                                .then(
                                                    if (xmbPivotMaxWidthDp != null) {
                                                        Modifier.widthIn(max = xmbPivotMaxWidthDp)
                                                    } else {
                                                        Modifier
                                                    },
                                                )
                                                .fillMaxWidth()
                                                .testTag("shell_psp_xmb_pivot_strip"),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            AdaptiveCompactNavBar(
                                                items = state.navLayout.pivotItems,
                                                selectedItem = state.selectedDestination.takeIf { it in state.navLayout.pivotItems },
                                                overflowFadeColor = cs.surfaceContainerLow,
                                                contentPadding = PaddingValues(
                                                    horizontal = (spacingUnit * 0.25f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing),
                                                    vertical = 0.dp,
                                                ),
                                                horizontalArrangement = Arrangement.SpaceEvenly,
                                                scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.8f).coerceIn(6.dp, 12.dp)),
                                                verticalAlignment = Alignment.CenterVertically,
                                                overflowLabelStyle = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    letterSpacing = layout.headerLetterSpacing.sp,
                                                ),
                                                overflowTabHorizontalPadding = LocalLinkpointDensity.current.microSpacing,
                                            ) { dest, itemModifier, isScrollable ->
                                                val active = state.isDestinationActive(dest)
                                                val badgeCount = state.badgeCount(dest)
                                                Column(
                                                    modifier = itemModifier
                                                        .minimumInteractiveComponentSize()
                                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                        .clip(navShape)
                                                        .shellTabSelectable(
                                                            selected = active,
                                                            shape = navShape,
                                                            onClick = { state.onSelectDestination(dest) },
                                                        )
                                                        .padding(horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else LocalLinkpointDensity.current.microSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                                                        .testTag("xmb_pivot_tab_${dest.testTagKey}"),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.Center,
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterHorizontally),
                                                    ) {
                                                        Text(
                                                            text = localizedTabLabel(dest),
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Light,
                                                            letterSpacing = layout.headerLetterSpacing.sp,
                                                            color = if (active) chromeColors.primaryForeground else chromeColors.secondaryForeground,
                                                            maxLines = 1,
                                                            softWrap = !isScrollable,
                                                            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                                            modifier = if (isScrollable) Modifier else Modifier.weight(1f, fill = false),
                                                        )
                                                        if (badgeCount > 0) {
                                                            ShellTabBadge(
                                                                count = badgeCount,
                                                                destination = dest,
                                                                active = active,
                                                                testTag = "xmb_pivot_badge_${dest.testTagKey}",
                                                            )
                                                        }
                                                    }
                                                    Spacer(Modifier.height(2.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .width(if (active) 24.dp else 0.dp)
                                                            .height(2.dp)
                                                            .clip(LocalLinkpointLook.current.badgeShape)
                                                            .background(if (active) chromeColors.accentForeground else Color.Transparent)
                                                            .then(if (active) Modifier.testTag("xmb_pivot_active_bar_${dest.testTagKey}") else Modifier),
                                                    )
                                                }
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 2.dp, bottom = LocalLinkpointDensity.current.microSpacing)
                                                    .testTag("shell_psp_xmb_dot_axis"),
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.CenterHorizontally),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                state.navLayout.pivotItems.forEach { dest ->
                                                    val active = state.isDestinationActive(dest)
                                                    Box(
                                                        modifier = Modifier
                                                            .size(if (active) 7.dp else 5.dp)
                                                            .clip(LocalLinkpointLook.current.statusDotShape)
                                                            .background(if (active) chromeColors.accentForeground else chromeColors.secondaryForeground)
                                                            .testTag("xmb_pivot_dot_${dest.testTagKey}"),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (bookLeadingPaneWidthDp != null) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth(),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            xmbPivotStripContent()
                                        }
                                    } else {
                                        xmbPivotStripContent()
                                    }
                                }
                                if (!compactPolicy.collapseHeaderToSingleLine) {
                                    Spacer(Modifier.height((spacingUnit * 0.5f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing)))
                                }
                                ThemedHorizontalDivider(thickness = chromeRuleWidth, color = chromeColors.primaryForeground.copy(alpha = 0.16f))
                            },
                        ) {
                            ShellHeaderRow(
                                state = state,
                                titleStyle = MaterialTheme.typography.titleMedium,
                                titleFontWeight = FontWeight.Light,
                                titleColor = chromeColors.primaryForeground,
                                subtitleColor = chromeColors.accentForeground,
                                collapseToSingleLine = collapseHeader,
                            )
                        }
                    }
                },
                bottomBar = if (renderedNavChromeMode == RenderedNavChromeMode.START_RAIL) {
                    null
                } else {
                    {
                        ShellBottomBarContainer(
                            minHeight = dockBarHeight,
                            color = cs.surfaceContainerLow,
                            border = chromeBorder,
                            tonalElevation = chromeElevation,
                            shadowElevation = chromeElevation,
                            applySurfaceTreatment = true,
                            modifier = Modifier.testTag("shell_psp_xmb_crossbar"),
                        ) {
                            ThemedHorizontalDivider(thickness = chromeRuleWidth, color = chromeColors.accentForeground.copy(alpha = 0.30f))
                            AdaptiveCompactNavBar(
                                items = state.navLayout.compactItems,
                                selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                overflowFadeColor = cs.surfaceContainerLow,
                                contentPadding = LocalLinkpointDensity.current.compactContentPadding,
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.6f).coerceIn(4.dp, 8.dp)),
                                verticalAlignment = Alignment.CenterVertically,
                                overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            ) { dest, itemModifier, isScrollable ->
                                val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                Column(
                                    modifier = itemModifier
                                        .minimumInteractiveComponentSize()
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                        .clip(navShape)
                                        .shellTabSelectable(
                                            selected = active,
                                            shape = navShape,
                                            onClick = { state.onSelectDestination(dest) },
                                        )
                                        .padding(vertical = 3.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                                        .testTag("nav_tab_${dest.testTagKey}"),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(if (active) 32.dp else 24.dp)
                                            .clip(activeHaloShape)
                                            .background(if (active) cs.primary.copy(alpha = 0.24f) else Color.Transparent),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ShellBadgedTabIcon(
                                            destination = dest,
                                            badgeCount = state.badgeCount(dest),
                                            tint = if (active) chromeColors.accentForeground else chromeColors.secondaryForeground,
                                            iconSize = if (active) 22.dp else 18.dp,
                                            active = active,
                                        )
                                    }
                                    Text(
                                        text = localizedTabLabel(dest),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Light,
                                        color = if (active) chromeColors.primaryForeground else chromeColors.secondaryForeground,
                                        maxLines = 1,
                                        softWrap = !isScrollable,
                                        overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                },
                content = content,
            )
        }
    }
}

/**
 * 17. Mac OS X Aqua: Jaguar/Panther brushed horizontal pinstripe header, left-aligned
 * translucent traffic-light gel controls, and floating refractive glass Dock with active dot.
 */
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
                val railBudget = resolveShellRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                    dividerThickness = chromeRuleWidth,
                    baseExtraFixedHeight = if (compactPolicy.mergeHeaderIntoRail) compactRailHeaderExtraHeight else 0.dp,
                )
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
                    minHeaderHeight = railBudget.minHeaderHeight,
                    extraFixedHeight = railBudget.extraFixedHeight,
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
                            topContent = {
                                MacAquaTrafficLights()
                            },
                        )
                        ThemedHorizontalDivider(thickness = chromeRuleWidth)
                    }
                    state.navLayout.wideItems.forEach { dest ->
                        val active = state.isDestinationActive(dest)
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
                            iconTint = if (active) railTabGelStyle.contentColor else cs.onSurfaceVariant,
                            labelText = localizedTabLabel(dest, useRailLabel = true),
                            modifier = itemModifier,
                            iconSize = if (isCompressed) 18.dp else 20.dp,
                            labelColor = if (active) railTabGelStyle.contentColor else cs.onSurfaceVariant,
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
                val pinstripeTitleColor = ColorContrast.bestOnMacAquaPinstripeColor(
                    base = cs.surfaceContainerHigh,
                    stripeColor = cs.onSurface,
                    preferred = cs.onSurface,
                    alternate = cs.onBackground,
                    minRatio = look.textFloor,
                )
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.macAquaPinstripe(base = cs.surfaceContainerHigh, stripeColor = cs.onSurface),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleFontWeight = FontWeight.SemiBold,
                            titleColor = pinstripeTitleColor,
                            leadingContent = {
                                Box(Modifier.padding(end = LocalLinkpointDensity.current.listSpacing)) {
                                    MacAquaTrafficLights()
                                }
                            },
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.screenPadding,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                bottom = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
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
                                        tint = if (active) dockTabGelStyle.contentColor else cs.onSurfaceVariant,
                                        iconSize = 19.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (active) dockTabGelStyle.contentColor else cs.onSurfaceVariant,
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
