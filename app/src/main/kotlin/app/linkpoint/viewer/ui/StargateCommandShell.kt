package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.borderStroke
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedBorder
import java.util.Locale

/**
 * Exhaustive 7-sector SGC chevron mapping for all 13 [NavDestination] entries in [StargateCommandShell].
 */
internal enum class StargateChevronSector(
    val chevronIndex: Int,
    @param:StringRes val labelRes: Int,
) {
    COMMS(chevronIndex = 0, labelRes = R.string.shell_stargate_sector_comms),
    CONTACTS(chevronIndex = 1, labelRes = R.string.shell_stargate_sector_contacts),
    CARTOGRAPHY(chevronIndex = 2, labelRes = R.string.shell_stargate_sector_cartography),
    GATE_ROOM(chevronIndex = 3, labelRes = R.string.shell_stargate_sector_gate_room),
    ARMORY(chevronIndex = 4, labelRes = R.string.shell_stargate_sector_armory),
    OPERATIONS(chevronIndex = 5, labelRes = R.string.shell_stargate_sector_operations),
    COMMAND(chevronIndex = 6, labelRes = R.string.shell_stargate_sector_command),
    ;

    val chevronNumber: Int
        get() = chevronIndex + 1

    companion object {
        const val CHEVRON_COUNT: Int = 7

        fun forDestination(destination: NavDestination): StargateChevronSector = when (destination) {
            NavDestination.CHAT -> COMMS
            NavDestination.FRIENDS, NavDestination.RADAR, NavDestination.GROUPS -> CONTACTS
            NavDestination.MAP, NavDestination.PARCEL -> CARTOGRAPHY
            NavDestination.WORLD -> GATE_ROOM
            NavDestination.INVENTORY, NavDestination.OUTFITS -> ARMORY
            NavDestination.OBJECTS, NavDestination.TRANSACTIONS -> OPERATIONS
            NavDestination.MUTE_LIST, NavDestination.MORE -> COMMAND
        }
    }
}

private val STARGATE_COMPACT_INLINE_MIN_WIDTH: Dp = 480.dp
private val STARGATE_COMPACT_INLINE_WIDE_WIDTH: Dp = 600.dp
private val STARGATE_COMPACT_INLINE_STRIP_WIDE_WIDTH: Dp = 112.dp
private val STARGATE_COMPACT_INLINE_STRIP_COMPACT_WIDTH: Dp = 92.dp
private val STARGATE_COMPACT_INLINE_STRIP_HEIGHT: Dp = 10.dp
private val STARGATE_COMPACT_INLINE_READOUT_MAX_WIDTH: Dp = 56.dp
internal val STARGATE_COMPACT_HAIRLINE_STRIP_MAX_WIDTH: Dp = 112.dp
private val STARGATE_COMPACT_HAIRLINE_STRIP_HEIGHT: Dp = 6.dp
internal val STARGATE_FULL_STRIP_MAX_WIDTH: Dp = 168.dp
private val STARGATE_FULL_STRIP_HEIGHT: Dp = 10.dp

internal enum class StargateHeaderChevronMode {
    FULL_ROW,
    COMPACT_INLINE,
    COMPACT_HAIRLINE,
}

@Immutable
internal data class StargateHeaderChevronLayout(
    val mode: StargateHeaderChevronMode,
    val stripWidth: Dp,
    val stripHeight: Dp,
)

/**
 * Resolves how [StargateCommandShell] renders its 7-chevron telemetry strip across normal-height
 * and compact-height viewports, matching the bounded tiered degradation model in
 * [resolveDesktopMenuStargateTelemetryLayout]:
 * - Normal height (`!collapseHeaderToSingleLine`): bounded 168dp max-width x 10dp strip anchored
 *   at the start edge + locked-sector readout at the end edge.
 * - Compact height with effective width >= 480dp: compact 92-112dp x 10dp inline strip paired
 *   with a compact chevron readout (`CHV-07`) inside the single-line header row (keeping total
 *   header height <= 48dp).
 * - Compact height with effective width < 480dp (narrow phones or elevated font scale >= 1.5x):
 *   bounded 112dp max-width x 6dp hairline strip anchored at the start edge paired with a
 *   single-line chevron readout at the end edge above the single-line header row so title and
 *   actions keep full horizontal width without border collisions.
 */
internal fun resolveStargateHeaderChevronLayout(
    collapseHeaderToSingleLine: Boolean,
    viewportWidth: Dp,
    fontScale: Float = 1f,
): StargateHeaderChevronLayout {
    if (!collapseHeaderToSingleLine) {
        return StargateHeaderChevronLayout(
            mode = StargateHeaderChevronMode.FULL_ROW,
            stripWidth = STARGATE_FULL_STRIP_MAX_WIDTH,
            stripHeight = STARGATE_FULL_STRIP_HEIGHT,
        )
    }
    val effectiveWidth = (viewportWidth.coerceAtLeast(0.dp).value / fontScale.coerceAtLeast(1f)).dp
    return when {
        effectiveWidth >= STARGATE_COMPACT_INLINE_WIDE_WIDTH -> StargateHeaderChevronLayout(
            mode = StargateHeaderChevronMode.COMPACT_INLINE,
            stripWidth = STARGATE_COMPACT_INLINE_STRIP_WIDE_WIDTH,
            stripHeight = STARGATE_COMPACT_INLINE_STRIP_HEIGHT,
        )

        effectiveWidth >= STARGATE_COMPACT_INLINE_MIN_WIDTH -> StargateHeaderChevronLayout(
            mode = StargateHeaderChevronMode.COMPACT_INLINE,
            stripWidth = STARGATE_COMPACT_INLINE_STRIP_COMPACT_WIDTH,
            stripHeight = STARGATE_COMPACT_INLINE_STRIP_HEIGHT,
        )

        else -> StargateHeaderChevronLayout(
            mode = StargateHeaderChevronMode.COMPACT_HAIRLINE,
            stripWidth = STARGATE_COMPACT_HAIRLINE_STRIP_MAX_WIDTH,
            stripHeight = STARGATE_COMPACT_HAIRLINE_STRIP_HEIGHT,
        )
    }
}

/**
 * 10. Stargate Command: angular tactical shell crowned by a 7-chevron telemetry strip
 * with active chevron lock indicator and geometric bottom/side navigation.
 */
@Composable
internal fun StargateCommandShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val stargateColors = stargateTacticalColors(cs, surfaceBackground = cs.surfaceContainerLow)
    val activeSector = StargateChevronSector.forDestination(state.selectedDestination)
    val sectorLabel = stringResource(activeSector.labelRes)
    val sectorLabelUpper = sectorLabel.uppercase(Locale.getDefault())
    val destinationLabel = localizedTabLabel(
        destination = state.selectedDestination,
        casing = ShellTabLabelCasing.DEFAULT,
        useRailLabel = true,
    )
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth, fallback = 1.25.dp)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val viewportWidth = state.viewportWidthDp ?: rememberWindowWidthDp()
    val effectiveFontScale = currentEffectiveFontScale()
    val chevronLayout = resolveStargateHeaderChevronLayout(
        collapseHeaderToSingleLine = compactPolicy.collapseHeaderToSingleLine,
        viewportWidth = viewportWidth,
        fontScale = effectiveFontScale,
    )
    val railBaseGap = (panelGap * 0.75f).coerceIn(4.dp, 8.dp)
    val railBudget = resolveStargateRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        fontScale = effectiveFontScale,
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_stargate_root"),
    ) {
        if (compactPolicy.useStartRail) {
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier
                    .fillMaxHeight()
                    .background(cs.surfaceContainerLow)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_stargate_rail"),
                contentPadding = PaddingValues(
                    vertical = LocalLinkpointDensity.current.listSpacing,
                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = if (compactPolicy.isCompactHeight) SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT else 68.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = stargateColors.divider)
                }
                Text(
                    text = stringResource(R.string.shell_design_pack_sgc),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = stargateColors.labelColor,
                )
                if (compactPolicy.mergeHeaderIntoRail) {
                    StargateChevronStrip(
                        activeSector = activeSector,
                        destinationLabel = destinationLabel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(STARGATE_RAIL_CHEVRON_STRIP_HEIGHT),
                    )
                }
                ThemedHorizontalDivider(thickness = chromeRuleWidth, color = stargateColors.divider)
                val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                val railTabChromeColors = resolveStargateTabChromeColors(
                    colorScheme = cs,
                    activeSurface = activeTabColors.container,
                    inactiveSurface = cs.surfaceContainer,
                    outerSurface = cs.surfaceContainerLow,
                )
                state.navLayout.wideItems.forEach { dest ->
                    val active = state.isDestinationActive(dest)
                    ShellTabSurface(
                        selected = active,
                        shape = navShape,
                        color = if (active) railTabChromeColors.activeContainer else cs.surfaceContainer,
                        border = LocalLinkpointLook.current.borderStroke(
                            color = if (active) railTabChromeColors.activeBorder else railTabChromeColors.inactiveBorder,
                            width = if (active) (chromeRuleWidth * 1.25f).coerceAtLeast(1.5.dp) else chromeRuleWidth,
                        ),
                        onClick = { state.onSelectDestination(dest) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .railItemModifier(selected = active, destination = dest)
                            .shellChatDropTarget(state, dest, navShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                    ) {
                        ShellVerticalRailItemContent(
                            destination = dest,
                            badgeCount = state.badgeCount(dest),
                            active = active,
                            isCompressed = isCompressed,
                            iconTint = if (active) railTabChromeColors.activeContent else cs.onSurfaceVariant,
                            labelText = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing,
                                    horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                                ),
                            iconSize = if (isCompressed) 15.dp else 18.dp,
                            labelColor = if (active) railTabChromeColors.activeContent else cs.onSurfaceVariant,
                            labelFontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            leadingChrome = {
                                StargateChevronLockBar(
                                    active = active,
                                    activeColor = railTabChromeColors.activeContent,
                                    inactiveColor = railTabChromeColors.inactiveLockBar,
                                    modifier = Modifier.testTag("stargate_chevron_lock_${dest.testTagKey}"),
                                )
                            },
                        )
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth, color = stargateColors.divider)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surfaceContainerLow),
                ) {
                    // 7-chevron telemetry strip + technical coordinate lock readout
                    when (chevronLayout.mode) {
                        StargateHeaderChevronMode.FULL_ROW -> {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 2.dp),
                            ) {
                                val rowSpacing = 8.dp
                                val minStripWidth = minOf(96.dp, maxWidth * 0.35f)
                                val readoutMaxWidth = (maxWidth - minStripWidth - rowSpacing).coerceAtLeast(0.dp)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .padding(end = rowSpacing),
                                    ) {
                                        StargateChevronStrip(
                                            activeSector = activeSector,
                                            destinationLabel = destinationLabel,
                                            modifier = Modifier
                                                .widthIn(max = chevronLayout.stripWidth)
                                                .fillMaxWidth()
                                                .height(chevronLayout.stripHeight),
                                        )
                                    }
                                    Text(
                                        text = stringResource(
                                            R.string.shell_design_pack_chv_0_locked,
                                            activeSector.chevronNumber,
                                            sectorLabelUpper,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp,
                                        color = stargateColors.labelColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .widthIn(max = readoutMaxWidth)
                                            .testTag("stargate_chevron_readout"),
                                    )
                                }
                            }
                        }

                        StargateHeaderChevronMode.COMPACT_HAIRLINE -> {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = LocalLinkpointDensity.current.screenPadding,
                                        vertical = 2.dp,
                                    ),
                            ) {
                                val rowSpacing = LocalLinkpointDensity.current.compactSpacing
                                val minStripWidth = minOf(chevronLayout.stripWidth, maxWidth * 0.35f)
                                val readoutMaxWidth = (maxWidth - minStripWidth - rowSpacing).coerceAtLeast(0.dp)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .padding(end = rowSpacing),
                                    ) {
                                        StargateChevronStrip(
                                            activeSector = activeSector,
                                            destinationLabel = destinationLabel,
                                            modifier = Modifier
                                                .widthIn(max = chevronLayout.stripWidth)
                                                .fillMaxWidth()
                                                .height(chevronLayout.stripHeight),
                                        )
                                    }
                                    Text(
                                        text = stringResource(
                                            R.string.shell_design_pack_chevron,
                                            activeSector.chevronNumber,
                                            sectorLabelUpper,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.8.sp,
                                        color = stargateColors.labelColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .widthIn(max = readoutMaxWidth)
                                            .testTag("stargate_chevron_readout"),
                                    )
                                }
                            }
                        }

                        StargateHeaderChevronMode.COMPACT_INLINE -> {
                            Spacer(Modifier.height(2.dp))
                        }
                    }
                    val headerSubtitle =
                        if (chevronLayout.mode == StargateHeaderChevronMode.FULL_ROW && state.subtitle.isNotBlank()) {
                            state.subtitle.trim().uppercase(Locale.getDefault())
                        } else {
                            ""
                        }
                    val soundButtonVerticalInset =
                        if (compactPolicy.collapseHeaderToSingleLine) {
                            LocalLinkpointDensity.current.compactSpacing.coerceAtMost(5.dp)
                        } else {
                            0.dp
                        }
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = stargateColors.divider) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            subtitleText = headerSubtitle,
                            titleStyle = MaterialTheme.typography.titleMedium,
                            titleColor = stargateColors.labelColor,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = 1.4.sp,
                            trailingActions = {
                                if (chevronLayout.mode == StargateHeaderChevronMode.COMPACT_INLINE) {
                                    val readoutGap = LocalLinkpointDensity.current.compactSpacing
                                    val inlineSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                                    val inlineReadoutMaxWidth =
                                        STARGATE_COMPACT_INLINE_READOUT_MAX_WIDTH * effectiveFontScale.coerceAtLeast(1f)
                                    val compactInlineReadout = stringResource(
                                        R.string.shell_design_pack_chv_0_locked,
                                        activeSector.chevronNumber,
                                        sectorLabelUpper,
                                    ).substringBefore(" · ").substringBefore("・")
                                    StargateChevronStrip(
                                        activeSector = activeSector,
                                        destinationLabel = destinationLabel,
                                        modifier = Modifier
                                            .width(chevronLayout.stripWidth)
                                            .height(chevronLayout.stripHeight),
                                    )
                                    Spacer(Modifier.width(readoutGap))
                                    Text(
                                        text = compactInlineReadout,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.8.sp,
                                        color = stargateColors.labelColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .widthIn(max = inlineReadoutMaxWidth)
                                            .testTag("stargate_chevron_readout"),
                                    )
                                    Spacer(Modifier.width(inlineSpacing))
                                    HeaderActionIcons(
                                        state = state,
                                        reservedLeadingWidthDp =
                                        chevronLayout.stripWidth + readoutGap + inlineReadoutMaxWidth + inlineSpacing,
                                        soundButtonVerticalInset = soundButtonVerticalInset,
                                    )
                                } else {
                                    HeaderActionIcons(
                                        state = state,
                                        soundButtonVerticalInset = soundButtonVerticalInset,
                                    )
                                }
                            },
                            modifier = Modifier
                                .testTag("shell_stargate_header")
                                .padding(
                                    start = LocalLinkpointDensity.current.screenPadding,
                                    end = LocalLinkpointDensity.current.microSpacing,
                                    top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else 2.dp,
                                    bottom = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                ),
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerLow,
                    tonalElevation = chromeElevation,
                    shadowElevation = chromeElevation,
                    modifier = Modifier.testTag("shell_stargate_dock"),
                ) {
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = stargateColors.divider)
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.compactSpacing,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                        horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                        overflowFadeColor = cs.surfaceContainerLow,
                        overflowLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val activeTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                        val dockTabChromeColors = resolveStargateTabChromeColors(
                            colorScheme = cs,
                            activeSurface = activeTabColors.container,
                            inactiveSurface = cs.surfaceContainerLow,
                            outerSurface = cs.surfaceContainerLow,
                        )
                        Box(
                            modifier = itemModifier
                                .defaultMinSize(minHeight = 52.dp)
                                .clip(navShape)
                                .background(if (active) dockTabChromeColors.activeContainer else Color.Transparent)
                                .themedBorder(
                                    color = if (active) dockTabChromeColors.activeBorder else dockTabChromeColors.inactiveBorder,
                                    width = if (active) chromeRuleWidth else (chromeRuleWidth * 0.6f).coerceAtLeast(0.75.dp),
                                    shape = navShape,
                                )
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                )
                                .padding(
                                    vertical = LocalLinkpointDensity.current.compactSpacing,
                                    horizontal = if (isScrollable) LocalLinkpointDensity.current.compactSpacing else 2.dp,
                                )
                                .testTag("nav_tab_${dest.testTagKey}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                StargateChevronLockBar(
                                    active = active,
                                    activeColor = dockTabChromeColors.activeContent,
                                    inactiveColor = dockTabChromeColors.inactiveLockBar,
                                    modifier = Modifier.testTag("stargate_chevron_lock_${dest.testTagKey}"),
                                )
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = state.badgeCount(dest),
                                    tint = if (active) dockTabChromeColors.activeContent else cs.onSurfaceVariant,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) dockTabChromeColors.activeContent else cs.onSurfaceVariant,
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

@Composable
internal fun StargateChevronLockBar(
    active: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(if (active) 18.dp else 8.dp)
            .height(2.5.dp)
            .background(if (active) activeColor else inactiveColor),
    )
}

@Immutable
internal data class StargateTabChromeColors(
    val activeBorder: Color,
    val activeContainer: Color,
    val activeContent: Color,
    val inactiveBorder: Color,
    val inactiveLockBar: Color,
)

internal fun resolveStargateTabChromeColors(
    colorScheme: ColorScheme,
    activeSurface: Color,
    inactiveSurface: Color,
    outerSurface: Color = colorScheme.surfaceContainerLow,
): StargateTabChromeColors {
    val activeBg = activeSurface.copy(alpha = 1f)
    val outerBg = outerSurface.copy(alpha = 1f)
    val inactiveBg = inactiveSurface.copy(alpha = 1f)
    val defaultActiveContent = colorScheme.onPrimaryContainer.copy(alpha = 1f)
    val singleSurfaceBorder = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = activeBg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val (activeBorder, activeContainer, activeContent) = if (
        ColorContrast.contrastRatio(singleSurfaceBorder, activeBg) >= ColorContrast.WCAG_AA_CHROME &&
        ColorContrast.contrastRatio(singleSurfaceBorder, outerBg) >= ColorContrast.WCAG_AA_CHROME
    ) {
        Triple(singleSurfaceBorder, activeBg, defaultActiveContent)
    } else {
        val dualSurfaceBorder = ColorContrast.ensureMinContrastAgainstBoth(
            fg = colorScheme.primary,
            bg1 = activeBg,
            bg2 = outerBg,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
        if (
            ColorContrast.contrastRatio(dualSurfaceBorder, activeBg) >= ColorContrast.WCAG_AA_CHROME &&
            ColorContrast.contrastRatio(dualSurfaceBorder, outerBg) >= ColorContrast.WCAG_AA_CHROME
        ) {
            Triple(dualSurfaceBorder, activeBg, defaultActiveContent)
        } else {
            val borderAnchor = ColorContrast.highestContrastAnchor(outerBg)
            val adjustedContainer = ColorContrast.ensureMinContrast(
                fg = activeBg,
                bg = borderAnchor,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val adjustedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                fg = colorScheme.primary,
                bg1 = adjustedContainer,
                bg2 = outerBg,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val adjustedContent = ColorContrast.bestOnColor(
                container = adjustedContainer,
                preferred = defaultActiveContent,
                alternate = colorScheme.onSurface,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            Triple(adjustedBorder, adjustedContainer, adjustedContent)
        }
    }
    val inactiveStroke = ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = inactiveBg,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return StargateTabChromeColors(
        activeBorder = activeBorder,
        activeContainer = activeContainer,
        activeContent = activeContent,
        inactiveBorder = inactiveStroke,
        inactiveLockBar = inactiveStroke,
    )
}
