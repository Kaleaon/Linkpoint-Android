package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.resolveStargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame

internal const val NON_WORLD_SPLIT_PRIMARY_WEIGHT = 0.56f
internal const val NON_WORLD_SPLIT_SECONDARY_WEIGHT = 0.44f
internal const val PERSISTENT_BOTH_HORIZONTAL_MIN_WIDTH_DP = 520f

/** Display mode for the persistent Radar and Map side pane on non-detail destinations. */
enum class PersistentSidePaneMode {
    BOTH,
    RADAR,
    MAP,
    ;

    fun next(): PersistentSidePaneMode = when (this) {
        BOTH -> RADAR
        RADAR -> MAP
        MAP -> BOTH
    }
}

/** Destinations that host a contextual two-pane detail split on wide/foldable layouts. */
internal val NON_WORLD_DETAIL_DESTINATIONS: Set<NavDestination> = setOf(
    NavDestination.CHAT,
    NavDestination.INVENTORY,
    NavDestination.RADAR,
    NavDestination.MAP,
    NavDestination.OUTFITS,
    NavDestination.OBJECTS,
    NavDestination.PARCEL,
    NavDestination.TRANSACTIONS,
    NavDestination.MUTE_LIST,
)

/** Returns `true` when [this] destination renders a contextual detail pane in the 56/44 split. */
internal fun NavDestination.isDetailSplitDestination(): Boolean = this in NON_WORLD_DETAIL_DESTINATIONS

/**
 * Returns `true` when [PersistentRadarMapPane] in [PersistentSidePaneMode.BOTH] has enough
 * horizontal room (`availableWidthDp > availableHeightDp` and `availableWidthDp >= 520.dp`) to
 * place Radar and Map side by side in a `Row` rather than stacked vertically in a `Column`.
 */
internal fun shouldStackPersistentBothHorizontally(
    availableWidthDp: Float,
    availableHeightDp: Float,
): Boolean = availableWidthDp > availableHeightDp &&
    availableWidthDp >= PERSISTENT_BOTH_HORIZONTAL_MIN_WIDTH_DP

/**
 * Returns the complementary default [PersistentSidePaneMode] when the primary destination is
 * [NavDestination.RADAR] or [NavDestination.MAP], or `null` for all other destinations.
 */
internal fun complementaryDefaultSidePaneModeFor(
    destination: NavDestination,
): PersistentSidePaneMode? = when (destination) {
    NavDestination.RADAR -> PersistentSidePaneMode.MAP
    NavDestination.MAP -> PersistentSidePaneMode.RADAR
    else -> null
}

/**
 * Resolves the effective [PersistentSidePaneMode] for [destination], applying the complementary
 * default on [NavDestination.RADAR] and [NavDestination.MAP] until the user explicitly selects
 * or cycles a mode on that destination.
 */
internal fun resolveEffectiveSidePaneMode(
    destination: NavDestination,
    paneMode: PersistentSidePaneMode,
    hasExplicitModeForDestination: Boolean,
): PersistentSidePaneMode = if (hasExplicitModeForDestination) {
    paneMode
} else {
    complementaryDefaultSidePaneModeFor(destination) ?: paneMode
}

/**
 * Returns `true` when the switchable Radar/Map secondary pane is visible for [destination] in a
 * non-world split layout (all 11 non-world destinations whenever split mode is active and the
 * side pane is expanded).
 */
internal fun isSwitchableSecondaryPaneVisible(
    destination: NavDestination,
    availWidthDp: Float,
    posture: WindowPostureState,
    sidePaneVisible: Boolean,
    availHeightDp: Float = COMPACT_HEIGHT_MIN_DP,
): Boolean = destination != NavDestination.WORLD &&
    sidePaneVisible &&
    resolveNonWorldSplitMode(availWidthDp, posture, availHeightDp) != SplitCockpitMode.NONE

/**
 * Resolves the active split mode for non-world destinations.
 *
 * Tabletop-posture foldables activate a vertical hinge-aligned split; book-posture foldables
 * (including `600..839.dp`) and wide flat viewports (`>= 840.dp` wide and `>= 480.dp` tall)
 * activate the horizontal split. Compact-height landscape phones (`< 480.dp` tall), narrow phone
 * layouts (`< 600.dp`), and flat portrait layouts below `840.dp` remain single-pane.
 */
internal fun resolveNonWorldSplitMode(
    availWidthDp: Float,
    posture: WindowPostureState,
    availHeightDp: Float = COMPACT_HEIGHT_MIN_DP,
): SplitCockpitMode = when {
    posture.isTabletop -> SplitCockpitMode.TABLETOP

    posture.isBook -> SplitCockpitMode.BOOK

    availWidthDp >= WIDE_SPLIT_MIN_WIDTH_DP && availHeightDp >= COMPACT_HEIGHT_MIN_DP ->
        SplitCockpitMode.WIDE_HORIZONTAL

    else -> SplitCockpitMode.NONE
}

/**
 * Guards the `Ctrl+K` shortcut that cycles [PersistentSidePaneMode] so it never fires while
 * typing in a text field, while a modal dialog/sheet is open, or when the persistent Radar/Map
 * pane is not visible.
 */
internal fun shouldCyclePersistentPaneOnKeyEvent(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    textInputFocused: Boolean,
    hasOpenModal: Boolean,
    isPersistentRadarMapVisible: Boolean,
): Boolean = type == KeyEventType.KeyDown &&
    isCtrlPressed &&
    key == Key.K &&
    !textInputFocused &&
    !hasOpenModal &&
    isPersistentRadarMapVisible

/**
 * Persistent 56/44 (or tabletop/book-posture hinge-aligned) two-pane split host for non-world
 * destinations outside Login.
 *
 * Detail-capable destinations (`CHAT`, `INVENTORY`, `RADAR`, `MAP`, `OUTFITS`, `OBJECTS`, `PARCEL`,
 * `TRANSACTIONS`, `MUTE_LIST`) render [NonWorldDetailSidePane] in the secondary pane; all other
 * non-Login destinations render [PersistentRadarMapPane] with a `BOTH` / `RADAR` / `MAP` toggle.
 */
@Composable
internal fun NonWorldSplitHost(
    host: ViewerHost,
    destination: NavDestination,
    splitMode: SplitCockpitMode,
    posture: WindowPostureState,
    containerOriginInWindow: Offset,
    containerWidthPx: Float,
    containerHeightPx: Float,
    paneMode: PersistentSidePaneMode,
    onCyclePaneMode: () -> Unit,
    onSelectPaneMode: (PersistentSidePaneMode) -> Unit,
    modifier: Modifier = Modifier,
    sidePaneVisible: Boolean = true,
    onToggleSidePaneVisible: () -> Unit = {},
    selectionState: NonWorldSplitSelectionState = remember { NonWorldSplitSelectionState() },
    hasExplicitPaneMode: Boolean? = null,
    primaryContent: @Composable () -> Unit,
) {
    val isSplitDetailActive = splitMode != SplitCockpitMode.NONE && sidePaneVisible
    SideEffect {
        selectionState.isSplitDetailPaneActive = isSplitDetailActive
    }
    val density = LocalDensity.current
    val wrappedPrimaryContent: @Composable () -> Unit = {
        CompositionLocalProvider(LocalNonWorldSplitSelection provides selectionState) {
            primaryContent()
        }
    }
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val isStargate = pack.navChrome == NavChrome.STARGATE_COMMAND
    val stargateColors = if (isStargate) {
        resolveStargateTacticalColors(
            accentColor = cs.primary,
            containerColor = look.panelSurface,
            colorScheme = cs,
        )
    } else {
        null
    }
    var localExplicitMode by remember(destination) { mutableStateOf(false) }
    var lastObservedPaneMode by remember(destination) { mutableStateOf(paneMode) }
    if (hasExplicitPaneMode == null && paneMode != lastObservedPaneMode) {
        lastObservedPaneMode = paneMode
        localExplicitMode = true
    }
    val effectiveHasExplicitMode = hasExplicitPaneMode ?: localExplicitMode
    val effectivePaneMode = resolveEffectiveSidePaneMode(
        destination = destination,
        paneMode = paneMode,
        hasExplicitModeForDestination = effectiveHasExplicitMode,
    )
    val handleCyclePaneMode: () -> Unit = {
        if (hasExplicitPaneMode != null) {
            onCyclePaneMode()
        } else {
            val nextMode = effectivePaneMode.next()
            localExplicitMode = true
            lastObservedPaneMode = nextMode
            if (paneMode == effectivePaneMode) {
                onCyclePaneMode()
            } else {
                onSelectPaneMode(nextMode)
            }
        }
    }
    val handleSelectPaneMode: (PersistentSidePaneMode) -> Unit = { selected ->
        if (hasExplicitPaneMode == null) {
            localExplicitMode = true
            lastObservedPaneMode = selected
        }
        onSelectPaneMode(selected)
    }
    val secondaryContent: @Composable (Modifier) -> Unit = { paneModifier ->
        CompositionLocalProvider(LocalNonWorldSplitSelection provides selectionState) {
            Box(
                modifier = paneModifier.testTag("non_world_split_secondary_pane"),
            ) {
                if (destination.isDetailSplitDestination()) {
                    NonWorldDetailSidePane(
                        host = host,
                        destination = destination,
                        paneMode = effectivePaneMode,
                        onCyclePaneMode = handleCyclePaneMode,
                        onSelectPaneMode = handleSelectPaneMode,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    PersistentRadarMapPane(
                        host = host,
                        paneMode = effectivePaneMode,
                        onCyclePaneMode = handleCyclePaneMode,
                        onSelectPaneMode = handleSelectPaneMode,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    val sidePaneToggleRail: @Composable () -> Unit = {
        val railContainerColor = if (isStargate) look.panelSurface else cs.surfaceContainerLow
        val railIconTint = stargateColors?.chevronActive ?: cs.onSurfaceVariant
        val railModifier = Modifier
            .width(48.dp)
            .fillMaxHeight()
            .background(railContainerColor)
            .then(
                if (stargateColors != null) {
                    Modifier.stargateTacticalFrame(
                        borderColor = stargateColors.border,
                        chevronColor = stargateColors.chevronActive,
                        chamferSize = 6.dp,
                    )
                } else {
                    Modifier
                },
            )
            .audioClickable(role = Role.Button) { onToggleSidePaneVisible() }
            .testTag("non_world_side_pane_toggle")
        Box(
            modifier = railModifier,
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing / 2),
            ) {
                if (isStargate) {
                    StargateChevronTelemetryAccent(
                        accentColor = cs.primary,
                        containerColor = railContainerColor,
                        chevronCount = 3,
                        activeIndex = if (sidePaneVisible) 0 else 2,
                        compact = true,
                    )
                }
                Icon(
                    imageVector = if (sidePaneVisible) {
                        Icons.AutoMirrored.Filled.KeyboardArrowRight
                    } else {
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft
                    },
                    contentDescription = stringResource(
                        if (sidePaneVisible) {
                            R.string.shell_side_pane_hide
                        } else {
                            R.string.shell_side_pane_show
                        },
                    ),
                    tint = railIconTint,
                )
            }
        }
    }

    val sidePaneToggleBar: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .audioClickable(role = Role.Button) { onToggleSidePaneVisible() }
                .testTag("non_world_side_pane_toggle"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (sidePaneVisible) {
                    Icons.Filled.KeyboardArrowDown
                } else {
                    Icons.Filled.KeyboardArrowUp
                },
                contentDescription = stringResource(
                    if (sidePaneVisible) {
                        R.string.shell_side_pane_hide
                    } else {
                        R.string.shell_side_pane_show
                    },
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (!sidePaneVisible && splitMode != SplitCockpitMode.TABLETOP) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .testTag("non_world_split_host"),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag("non_world_split_primary_pane"),
            ) {
                wrappedPrimaryContent()
            }
            if (stargateColors != null) {
                ThemedVerticalDivider(color = stargateColors.border)
            } else {
                ThemedVerticalDivider()
            }
            sidePaneToggleRail()
        }
        return
    }

    when (splitMode) {
        SplitCockpitMode.TABLETOP -> {
            val hingeBounds = posture.hingeBoundsPx
            val geometry = hingeBounds?.let { bounds ->
                with(density) {
                    computeHingeSplitGeometry(
                        containerOriginPx = containerOriginInWindow.y,
                        containerSizePx = containerHeightPx,
                        hingeStartPx = bounds.top.toFloat(),
                        hingeEndPx = bounds.bottom.toFloat(),
                        minHingeGapPx = DEFAULT_MIN_CREASE_GAP_DP.dp.toPx(),
                        minPaneSizePx = DEFAULT_MIN_PANE_SIZE_DP.dp.toPx(),
                    )
                }
            }
            val hingeGapDp = with(density) {
                geometry?.hingeGapPx?.toDp() ?: DEFAULT_MIN_CREASE_GAP_DP.dp
            }
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .testTag("non_world_split_host"),
            ) {
                val topModifier = when {
                    geometry != null ->
                        Modifier
                            .fillMaxWidth()
                            .height(with(density) { geometry.leadingSizePx.toDp() })

                    sidePaneVisible ->
                        Modifier
                            .fillMaxWidth()
                            .weight(NON_WORLD_SPLIT_PRIMARY_WEIGHT)

                    else ->
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                }
                Box(
                    modifier = topModifier.testTag("non_world_split_primary_pane"),
                ) {
                    wrappedPrimaryContent()
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(hingeGapDp)
                        .background(cs.background)
                        .testTag("posture_hinge_spacer"),
                ) {
                    val hingeDividerColor = stargateColors?.border ?: cs.outlineVariant
                    ThemedHorizontalDivider(
                        color = hingeDividerColor,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                    if (isStargate) {
                        StargateChevronTelemetryAccent(
                            accentColor = cs.primary,
                            containerColor = cs.background,
                            chevronCount = 3,
                            activeIndex = 1,
                            compact = true,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    ThemedHorizontalDivider(
                        color = hingeDividerColor,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
                if (sidePaneVisible) {
                    secondaryContent(Modifier.weight(1f).fillMaxWidth())
                    ThemedHorizontalDivider()
                }
                sidePaneToggleBar()
            }
        }

        SplitCockpitMode.BOOK -> {
            val hingeBounds = posture.hingeBoundsPx
            val geometry = hingeBounds?.let { bounds ->
                with(density) {
                    computeHingeSplitGeometry(
                        containerOriginPx = containerOriginInWindow.x,
                        containerSizePx = containerWidthPx,
                        hingeStartPx = bounds.left.toFloat(),
                        hingeEndPx = bounds.right.toFloat(),
                        minHingeGapPx = DEFAULT_MIN_CREASE_GAP_DP.dp.toPx(),
                        minPaneSizePx = DEFAULT_MIN_PANE_SIZE_DP.dp.toPx(),
                    )
                }
            }
            val hingeGapDp = with(density) {
                geometry?.hingeGapPx?.toDp() ?: DEFAULT_MIN_CREASE_GAP_DP.dp
            }
            Row(
                modifier = modifier
                    .fillMaxSize()
                    .testTag("non_world_split_host"),
            ) {
                val leadingModifier = if (geometry != null) {
                    Modifier
                        .width(with(density) { geometry.leadingSizePx.toDp() })
                        .fillMaxHeight()
                } else {
                    Modifier
                        .weight(NON_WORLD_SPLIT_PRIMARY_WEIGHT)
                        .fillMaxHeight()
                }
                Box(
                    modifier = leadingModifier.testTag("non_world_split_primary_pane"),
                ) {
                    wrappedPrimaryContent()
                }
                Box(
                    modifier = Modifier
                        .width(hingeGapDp)
                        .fillMaxHeight()
                        .background(cs.background)
                        .testTag("posture_hinge_spacer"),
                ) {
                    if (stargateColors != null) {
                        ThemedVerticalDivider(
                            color = stargateColors.border,
                            modifier = Modifier.align(Alignment.CenterStart),
                        )
                        ThemedVerticalDivider(
                            color = stargateColors.border,
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    } else {
                        ThemedVerticalDivider(
                            modifier = Modifier.align(Alignment.CenterStart),
                        )
                        ThemedVerticalDivider(
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    }
                }
                secondaryContent(Modifier.weight(1f).fillMaxHeight())
                sidePaneToggleRail()
            }
        }

        SplitCockpitMode.WIDE_HORIZONTAL, SplitCockpitMode.DESKTOP_FLOATERS, SplitCockpitMode.NONE -> {
            Row(
                modifier = modifier
                    .fillMaxSize()
                    .testTag("non_world_split_host"),
            ) {
                Box(
                    modifier = Modifier
                        .weight(NON_WORLD_SPLIT_PRIMARY_WEIGHT)
                        .fillMaxHeight()
                        .testTag("non_world_split_primary_pane"),
                ) {
                    wrappedPrimaryContent()
                }
                if (stargateColors != null) {
                    ThemedVerticalDivider(color = stargateColors.border)
                } else {
                    ThemedVerticalDivider()
                }
                secondaryContent(
                    Modifier
                        .weight(NON_WORLD_SPLIT_SECONDARY_WEIGHT)
                        .fillMaxHeight(),
                )
                sidePaneToggleRail()
            }
        }
    }
}

/**
 * Contextual trailing detail pane for detail-capable destinations in the 56/44 split layout.
 */
@Composable
internal fun NonWorldDetailSidePane(
    host: ViewerHost,
    destination: NavDestination,
    paneMode: PersistentSidePaneMode =
        complementaryDefaultSidePaneModeFor(destination) ?: PersistentSidePaneMode.BOTH,
    onCyclePaneMode: () -> Unit = {},
    onSelectPaneMode: (PersistentSidePaneMode) -> Unit = {},
    modifier: Modifier = Modifier,
    selectionState: NonWorldSplitSelectionState = remember { NonWorldSplitSelectionState() },
) {
    val cs = MaterialTheme.colorScheme
    val region by host.session.region.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val balance by host.session.balance.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val mutes by host.session.muteList.collectAsStateWithLifecycle()

    val (panelTitle, panelSubtitle, summaryLine) = when (destination) {
        NavDestination.CHAT -> Triple(
            stringResource(R.string.tab_chat),
            region?.name ?: "—",
            "${nearby.size} nearby",
        )

        NavDestination.INVENTORY -> Triple(
            stringResource(R.string.tab_inventory),
            host.activeAccountLabel(),
            region?.name ?: "—",
        )

        NavDestination.RADAR -> Triple(
            stringResource(R.string.tab_radar),
            region?.name ?: "—",
            "${nearby.size} nearby",
        )

        NavDestination.MAP -> Triple(
            stringResource(R.string.tab_map),
            region?.name ?: "—",
            "${nearby.size} nearby",
        )

        NavDestination.OUTFITS -> Triple(
            stringResource(R.string.tab_outfits),
            host.activeAccountLabel(),
            region?.name ?: "—",
        )

        NavDestination.OBJECTS -> Triple(
            stringResource(R.string.tab_objects),
            region?.name ?: "—",
            parcel?.name?.ifBlank { "—" } ?: "—",
        )

        NavDestination.PARCEL -> Triple(
            stringResource(R.string.tab_parcel),
            parcel?.name?.ifBlank { "—" } ?: "—",
            "${parcel?.areaSqm ?: 0} m²",
        )

        NavDestination.TRANSACTIONS -> Triple(
            stringResource(R.string.dest_transactions_title),
            balance?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.lindenFallback(),
            region?.name ?: "—",
        )

        NavDestination.MUTE_LIST -> Triple(
            stringResource(R.string.tab_mute_list),
            "${mutes.size}",
            region?.name ?: "—",
        )

        else -> Triple(
            stringResource(destination.labelRes),
            region?.name ?: "—",
            "—",
        )
    }

    Box(
        modifier = modifier
            .padding(12.dp)
            .testTag("non_world_detail_pane"),
    ) {
        ThemedToolPanel(
            title = panelTitle,
            subtitle = panelSubtitle,
            accentColor = cs.primary,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = summaryLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("non_world_detail_summary"),
                )
                ThemedHorizontalDivider()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (destination) {
                        NavDestination.CHAT -> ChatDetailInspector(
                            host = host,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )

                        NavDestination.INVENTORY -> InventoryDetailInspector(
                            host = host,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )

                        NavDestination.RADAR -> Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("detail_inspector_radar"),
                        ) {
                            PersistentRadarMapPane(
                                host = host,
                                paneMode = paneMode,
                                onCyclePaneMode = onCyclePaneMode,
                                onSelectPaneMode = onSelectPaneMode,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        NavDestination.MAP -> Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("detail_inspector_map"),
                        ) {
                            PersistentRadarMapPane(
                                host = host,
                                paneMode = paneMode,
                                onCyclePaneMode = onCyclePaneMode,
                                onSelectPaneMode = onSelectPaneMode,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        NavDestination.OUTFITS -> OutfitsDetailInspector(
                            host = host,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )

                        NavDestination.OBJECTS -> ObjectsDetailInspector(
                            host = host,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )

                        NavDestination.PARCEL -> ParcelDetailInspector(
                            host = host,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )

                        NavDestination.TRANSACTIONS -> TransactionsDetailInspector(
                            host = host,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )

                        NavDestination.MUTE_LIST -> MuteListDetailInspector(
                            host = host,
                            selectionState = selectionState,
                            modifier = Modifier.fillMaxSize(),
                        )

                        else -> PersistentRadarMapPane(
                            host = host,
                            paneMode = paneMode,
                            onCyclePaneMode = onCyclePaneMode,
                            onSelectPaneMode = onSelectPaneMode,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Persistent Radar & Map side pane rendered on non-detail destinations with a mode chip
 * cycling `BOTH` -> `RADAR` -> `MAP` (`>= 48.dp` touch target).
 */
@Composable
internal fun PersistentRadarMapPane(
    host: ViewerHost,
    paneMode: PersistentSidePaneMode,
    onCyclePaneMode: () -> Unit,
    onSelectPaneMode: (PersistentSidePaneMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val radarLabel = stringResource(R.string.tab_radar)
    val mapLabel = stringResource(R.string.tab_map)
    val bothLabel = "$radarLabel + $mapLabel"
    val activeModeLabel = when (paneMode) {
        PersistentSidePaneMode.BOTH -> bothLabel
        PersistentSidePaneMode.RADAR -> radarLabel
        PersistentSidePaneMode.MAP -> mapLabel
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(cs.surfaceContainerLow)
            .testTag("persistent_radar_map_pane"),
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(cs.surfaceContainer)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ThemedChip(
                selected = true,
                onClick = onCyclePaneMode,
                label = {
                    Text(
                        text = activeModeLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("persistent_pane_mode_chip"),
            )
            ThemedChip(
                selected = paneMode == PersistentSidePaneMode.RADAR,
                onClick = { onSelectPaneMode(PersistentSidePaneMode.RADAR) },
                label = { Text(radarLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("persistent_pane_mode_radar"),
            )
            ThemedChip(
                selected = paneMode == PersistentSidePaneMode.MAP,
                onClick = { onSelectPaneMode(PersistentSidePaneMode.MAP) },
                label = { Text(mapLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("persistent_pane_mode_map"),
            )
        }
        ThemedHorizontalDivider()
        when (paneMode) {
            PersistentSidePaneMode.BOTH -> {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    if (shouldStackPersistentBothHorizontally(
                            availableWidthDp = maxWidth.value,
                            availableHeightDp = maxHeight.value,
                        )
                    ) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("persistent_pane_radar_section"),
                            ) {
                                RadarScreen(host = host)
                            }
                            ThemedVerticalDivider()
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("persistent_pane_map_section"),
                            ) {
                                MapScreen(host = host)
                            }
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .testTag("persistent_pane_radar_section"),
                            ) {
                                RadarScreen(host = host)
                            }
                            ThemedHorizontalDivider()
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .testTag("persistent_pane_map_section"),
                            ) {
                                MapScreen(host = host)
                            }
                        }
                    }
                }
            }

            PersistentSidePaneMode.RADAR -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("persistent_pane_radar_section"),
                ) {
                    RadarScreen(host = host)
                }
            }

            PersistentSidePaneMode.MAP -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("persistent_pane_map_section"),
                ) {
                    MapScreen(host = host)
                }
            }
        }
    }
}
