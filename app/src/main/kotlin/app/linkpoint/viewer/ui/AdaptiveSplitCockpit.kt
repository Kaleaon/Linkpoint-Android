package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedPopup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer

internal const val SPLIT_COCKPIT_WORLD_WEIGHT: Float = 0.56f
internal const val SPLIT_COCKPIT_DOCKED_WEIGHT: Float = 0.44f
internal val SPLIT_COCKPIT_EXPAND_CHIP_MIN_SIZE: Dp = 48.dp
internal val SPLIT_COCKPIT_EXPAND_HUD_GAP: Dp = 4.dp

/**
 * Additional bottom-edge clearance requested by shell chrome anchored at the bottom center of the
 * World viewport (such as the collapsed vertical `split_cockpit_expand` chip in `PORTRAIT_STACKED`
 * or `TABLETOP` modes) so World HUD clusters like `WorldChatBar` lift cleanly above it without
 * suppressing `WindowInsets.safeDrawing` bottom insets.
 */
internal val LocalWorldHudExtraBottomClearance = compositionLocalOf { 0.dp }

/**
 * Computes the extra bottom-edge HUD clearance required to keep bottom-anchored World HUD clusters
 * (such as `Hud2dClusterId.CHAT_BAR`) clear of the collapsed vertical `split_cockpit_expand` chip.
 *
 * Returns `0.dp` whenever Zen mode is active, split cockpit is unavailable or currently open, or
 * the split posture is horizontal (`WIDE_HORIZONTAL`, `BOOK`, `DESKTOP_FLOATERS`, `NONE`).
 */
internal fun resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
    isZen: Boolean,
    canSplit: Boolean,
    splitCockpitEnabled: Boolean,
    splitMode: SplitCockpitMode,
    menuItemVerticalPadding: Dp,
    measuredExpandChipHeight: Dp = 0.dp,
): Dp {
    val isVerticalSplit = splitMode == SplitCockpitMode.TABLETOP ||
        splitMode == SplitCockpitMode.PORTRAIT_STACKED
    if (isZen || !canSplit || splitCockpitEnabled || !isVerticalSplit) {
        return 0.dp
    }
    val chipHeight = maxOf(SPLIT_COCKPIT_EXPAND_CHIP_MIN_SIZE, measuredExpandChipHeight.coerceAtLeast(0.dp))
    return chipHeight + menuItemVerticalPadding.coerceAtLeast(0.dp) + SPLIT_COCKPIT_EXPAND_HUD_GAP
}

/** Switchable docked supporting pane tabs for Tablets & Foldables. */
enum class SplitCockpitPane(@param:StringRes val labelRes: Int, val icon: ImageVector) {
    CHAT(R.string.tab_chat, Icons.AutoMirrored.Filled.Chat),
    PEOPLE(R.string.tab_people, Icons.Filled.People),
    INVENTORY(R.string.tab_inventory, LinkpointIcons.Inventory.Object),
    MAP(R.string.tab_map, LinkpointIcons.Nav.WorldMap),
    SEARCH(R.string.shell_split_cockpit_pane_search, LinkpointIcons.Action.Search),
    OUTFITS(R.string.tab_outfits, LinkpointIcons.Avatar.Outfit),
    VOICE(R.string.shell_split_cockpit_pane_voice, Icons.Filled.RecordVoiceOver),
    OBJECTS(R.string.tab_objects, Icons.Filled.ViewInAr),
    PARCEL(R.string.tab_parcel, Icons.Filled.Landscape),
    SOUND(R.string.shell_split_cockpit_pane_sound, LinkpointIcons.Media.VolumeOn),
}

/** Cockpit-only tools that do not have dedicated primary entries on the persistent wide rail. */
internal val COCKPIT_ONLY_TOOLS: List<SplitCockpitPane> = listOf(
    SplitCockpitPane.SEARCH,
    SplitCockpitPane.VOICE,
    SplitCockpitPane.SOUND,
)

/** Evaluates split-cockpit eligibility from the centralized [LinkpointWindowClass]. */
internal fun isSplitCockpitEligible(windowClass: LinkpointWindowClass): Boolean = windowClass.allowSplitCockpit

/**
 * Evaluates split-cockpit eligibility using window dimensions and foldable [posture] via
 * [classifyLinkpointWindowClass] (portrait tablets `>= 768.dp x >= 900.dp`, landscape/square
 * tablets `>= 840.dp x >= 480.dp`, or separating `TABLETOP`/`BOOK` postures).
 */
internal fun isSplitCockpitEligible(
    windowWidthDp: Dp,
    windowHeightDp: Dp = COMPACT_HEIGHT_MIN_DP.dp,
    posture: WindowPostureState = WindowPostureState.FLAT,
): Boolean = classifyLinkpointWindowClass(
    widthDp = windowWidthDp.value,
    heightDp = windowHeightDp.value,
    posture = posture,
).allowSplitCockpit

/**
 * Returns the canonical `(worldWeight, dockedPaneWeight)` (`0.56f / 0.44f`) for the split
 * cockpit across all flat tablet and foldable split viewports, matching [NonWorldSplitHost]
 * and the Linkpoint design language specification.
 */
@Suppress("UNUSED_PARAMETER")
internal fun splitCockpitWeights(windowWidthDp: Dp): Pair<Float, Float> = SPLIT_COCKPIT_WORLD_WEIGHT to SPLIT_COCKPIT_DOCKED_WEIGHT

/** Returns the canonical `(worldWeight, dockedPaneWeight)` (`0.56f / 0.44f`) for [windowClass]. */
@Suppress("UNUSED_PARAMETER")
internal fun splitCockpitWeights(windowClass: LinkpointWindowClass): Pair<Float, Float> = SPLIT_COCKPIT_WORLD_WEIGHT to SPLIT_COCKPIT_DOCKED_WEIGHT

internal fun SplitCockpitPane.badgeCount(destinationBadges: Map<NavDestination, Int>): Int = when (this) {
    SplitCockpitPane.CHAT -> destinationBadges[NavDestination.CHAT] ?: 0
    SplitCockpitPane.PEOPLE -> destinationBadges[NavDestination.FRIENDS] ?: 0
    else -> 0
}

/** Maps a wide-rail [NavDestination] to its dockable [SplitCockpitPane], if supported. */
internal fun NavDestination.toSplitCockpitPane(): SplitCockpitPane? = when (this) {
    NavDestination.CHAT -> SplitCockpitPane.CHAT
    NavDestination.FRIENDS -> SplitCockpitPane.PEOPLE
    NavDestination.INVENTORY -> SplitCockpitPane.INVENTORY
    NavDestination.MAP -> SplitCockpitPane.MAP
    NavDestination.OUTFITS -> SplitCockpitPane.OUTFITS
    NavDestination.OBJECTS -> SplitCockpitPane.OBJECTS
    NavDestination.PARCEL -> SplitCockpitPane.PARCEL
    else -> null
}

/** Maps a docked [SplitCockpitPane] back to its primary wide-rail [NavDestination] for highlight & expand. */
internal fun SplitCockpitPane.toDockedNavDestination(): NavDestination? = when (this) {
    SplitCockpitPane.CHAT -> NavDestination.CHAT
    SplitCockpitPane.PEOPLE -> NavDestination.FRIENDS
    SplitCockpitPane.INVENTORY -> NavDestination.INVENTORY
    SplitCockpitPane.MAP -> NavDestination.MAP
    SplitCockpitPane.OUTFITS -> NavDestination.OUTFITS
    SplitCockpitPane.OBJECTS -> NavDestination.OBJECTS
    SplitCockpitPane.PARCEL -> NavDestination.PARCEL
    SplitCockpitPane.SEARCH, SplitCockpitPane.VOICE, SplitCockpitPane.SOUND -> null
}

/** Maps cockpit-only panes that have a full-screen `MoreScreen` destination. */
internal fun SplitCockpitPane.toMoreSubscreenKey(): String? = when (this) {
    SplitCockpitPane.SEARCH -> "GRID_SEARCH"
    SplitCockpitPane.SOUND -> "SOUND"
    else -> null
}

internal data class ShellDestinationSelectionResult(
    val destination: NavDestination,
    val splitPaneTab: SplitCockpitPane,
)

/**
 * Pure navigation resolver for persistent wide-rail taps: while in [NavDestination.WORLD] with
 * the split cockpit open, tapping any dockable destination updates [splitPaneTab] in-place
 * without leaving the live 3D world.
 */
internal fun resolveShellDestinationSelection(
    tapped: NavDestination,
    currentDestination: NavDestination,
    currentSplitPane: SplitCockpitPane,
    isSplitCockpitOpen: Boolean,
): ShellDestinationSelectionResult {
    if (isSplitCockpitOpen && currentDestination == NavDestination.WORLD) {
        val dockablePane = tapped.toSplitCockpitPane()
        if (dockablePane != null) {
            return ShellDestinationSelectionResult(
                destination = NavDestination.WORLD,
                splitPaneTab = dockablePane,
            )
        }
    }
    return ShellDestinationSelectionResult(
        destination = tapped,
        splitPaneTab = currentSplitPane,
    )
}

internal fun shouldRouteChatTriggerToDockedCockpit(
    currentDestination: NavDestination,
    splitCockpitAvailable: Boolean,
): Boolean = currentDestination == NavDestination.WORLD && splitCockpitAvailable

/**
 * Resolves the live [ScreenSubViewRegistry] key for the active docked [SplitCockpitPane],
 * returning `null` for panes that own their own tabs or have no sub-views.
 */
internal fun resolveSplitCockpitSubViewKey(
    pane: SplitCockpitPane,
    activePeopleHubTab: String? = null,
): String? = when (pane) {
    SplitCockpitPane.CHAT -> ScreenSubViewRegistry.SCREEN_CHAT

    // PeopleHubScreen owns its top parent tabs and each child sub-screen hosts its own
    // secondary filter strip beneath them.
    SplitCockpitPane.PEOPLE -> null

    SplitCockpitPane.INVENTORY -> ScreenSubViewRegistry.SCREEN_INVENTORY

    SplitCockpitPane.MAP -> ScreenSubViewRegistry.SCREEN_MAP

    SplitCockpitPane.SEARCH -> ScreenSubViewRegistry.SCREEN_SEARCH

    SplitCockpitPane.OUTFITS -> ScreenSubViewRegistry.SCREEN_OUTFITS

    SplitCockpitPane.OBJECTS -> ScreenSubViewRegistry.SCREEN_OBJECTS

    SplitCockpitPane.PARCEL -> ScreenSubViewRegistry.SCREEN_PARCEL

    SplitCockpitPane.VOICE,
    SplitCockpitPane.SOUND,
    -> null
}

/**
 * Adaptive Tablet & Foldable Split-Screen Cockpit supporting pane docked beside the live 3D
 * `WorldScreen`. Wrapped in [ThemedToolPanel] and driven by [LocalLinkpointLook] so all 21
 * Linkpoint Layout Packs render native borders, headers, dividers, and embedded sub-view bars.
 */
@Composable
fun AdaptiveSplitCockpitPane(
    host: ViewerHost,
    selected: SplitCockpitPane,
    onSelect: (SplitCockpitPane) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    onExpandFullScreen: (() -> Unit)? = null,
    isStackedVertical: Boolean = LocalWindowPosture.current.isTabletop,
    focusRequestNonce: Int = 0,
    onReturnFocusToViewport: (() -> Unit)? = null,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val performUiAudio = rememberUiAudioPerformer()
    val activePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
    val cockpitSubViewKey = resolveSplitCockpitSubViewKey(
        pane = selected,
        activePeopleHubTab = activePeopleHubTab,
    )
    val selectedLabel = stringResource(selected.labelRes)
    var toolsMenuExpanded by remember { mutableStateOf(false) }
    val toolsTriggerFocusRequester = remember { FocusRequester() }

    LaunchedEffect(focusRequestNonce) {
        if (focusRequestNonce > 0) {
            val _ = runCatching { toolsTriggerFocusRequester.requestFocus() }
        }
    }

    ThemedToolPanel(
        title = selectedLabel,
        accentColor = cs.primary,
        onClose = {
            performUiAudio(UiInteractionSound.DRAWER_CLOSE)
            onCollapse()
        },
        playCloseSound = false,
        closeTestTag = "split_cockpit_collapse",
        closeContentDescription = stringResource(
            if (isStackedVertical) {
                R.string.shell_root_collapse_bottom_cockpit
            } else {
                R.string.shell_root_collapse_side_cockpit
            },
        ),
        fillHeight = true,
        bodyPaddingOverride = PaddingValues(0.dp),
        bodySpacingOverride = 0.dp,
        headerActions = {
            val headerContentTint = LocalContentColor.current
            val toolsCd = stringResource(R.string.shell_root_split_cockpit_tools_cd)
            val toolsLabel = stringResource(R.string.shell_root_split_cockpit_tools)
            Box {
                ThemedSurface(
                    shape = look.chipShape,
                    containerColor = headerContentTint.copy(alpha = 0.12f),
                    contentColor = headerContentTint,
                    border = look.borderStroke(
                        color = headerContentTint.copy(alpha = 0.45f),
                        width = look.controlBorderWidth,
                    ),
                    useDefaultBorder = false,
                    applySurfaceTreatment = false,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .minimumInteractiveComponentSize()
                        .focusRequester(toolsTriggerFocusRequester)
                        .clip(look.chipShape)
                        .audioClickable(
                            role = Role.Button,
                            onClick = {
                                toolsMenuExpanded = true
                            },
                        )
                        .semantics(mergeDescendants = true) {
                            contentDescription = toolsCd
                        }
                        .linkpointExpandableState(
                            expanded = toolsMenuExpanded,
                            expandedStateLabel = stringResource(R.string.a11y_state_expanded),
                            collapsedStateLabel = stringResource(R.string.a11y_state_collapsed),
                        )
                        .testTag("split_cockpit_tools_menu_trigger"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Sliders,
                            contentDescription = null,
                            tint = headerContentTint,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (look.uppercaseLabels) toolsLabel.uppercase() else toolsLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = headerContentTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (toolsMenuExpanded) {
                    val density = LocalDensity.current
                    val menuOffsetY = with(density) { 52.dp.roundToPx() }
                    ThemedPopup(
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(0, menuOffsetY),
                        onDismissRequest = { toolsMenuExpanded = false },
                        properties = PopupProperties(focusable = true),
                        autoEmitOpen = false,
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            shape = look.panelShape,
                            containerColor = look.panelSurface,
                            contentColor = cs.onSurface,
                            border = LocalLinkpointLook.current.borderStroke(color = look.controlBorder, width = look.controlBorderWidth.coerceAtLeast(1.dp)),
                            modifier = Modifier
                                .widthIn(min = 188.dp, max = 240.dp)
                                .accessibleOverlayPane(toolsCd)
                                .testTag("split_cockpit_tools_menu"),
                        ) {
                            Column(
                                modifier = Modifier
                                    .width(IntrinsicSize.Max)
                                    .padding(vertical = 4.dp)
                                    .selectableGroup(),
                            ) {
                                for (pane in COCKPIT_ONLY_TOOLS) {
                                    val isSelected = selected == pane
                                    val rawPaneLabel = stringResource(pane.labelRes)
                                    val displayPaneLabel = if (look.uppercaseLabels) {
                                        rawPaneLabel.uppercase()
                                    } else {
                                        rawPaneLabel
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .height(IntrinsicSize.Min)
                                            .background(
                                                if (isSelected) {
                                                    cs.primary.copy(alpha = 0.12f)
                                                } else {
                                                    Color.Transparent
                                                },
                                            )
                                            .audioSelectable(
                                                selected = isSelected,
                                                role = Role.Tab,
                                                sound = UiInteractionSound.TAB_SWITCH,
                                                onClick = {
                                                    toolsMenuExpanded = false
                                                    onSelect(pane)
                                                },
                                            )
                                            .testTag("split_pane_tab_${pane.name.lowercase()}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .fillMaxHeight()
                                                .background(if (isSelected) cs.primary else Color.Transparent),
                                        )
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                        ) {
                                            Icon(
                                                imageVector = pane.icon,
                                                contentDescription = null,
                                                tint = if (isSelected) cs.primary else cs.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Text(
                                                text = displayPaneLabel,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (isSelected) cs.primary else cs.onSurface,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (isSelected) {
                                                Icon(
                                                    imageVector = LinkpointIcons.Status.Confirm,
                                                    contentDescription = null,
                                                    tint = cs.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (onExpandFullScreen != null) {
                ThemedIconButton(
                    onClick = {
                        performUiAudio(UiInteractionSound.TAB_SWITCH)
                        onExpandFullScreen()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("split_cockpit_expand_fullscreen"),
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = Icons.Filled.OpenInFull,
                        contentDescription = stringResource(
                            R.string.shell_root_split_cockpit_expand_fullscreen,
                            selectedLabel,
                        ),
                        tint = headerContentTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        modifier = modifier
            // ui-audio-quiet: Escape key returns focus to 3D viewport without control activation
            .onKeyEvent { event ->
                if (onReturnFocusToViewport != null &&
                    !toolsMenuExpanded &&
                    !host.worldInput.textInputFocused &&
                    !host.worldInput.overlayOpen &&
                    isHudReturnToViewportKey(event)
                ) {
                    onReturnFocusToViewport()
                    true
                } else {
                    false
                }
            }
            .testTag("adaptive_split_cockpit_pane"),
    ) {
        val suppressTopSubViewBar = shouldSuppressTopSubViewBar(
            navChrome = LocalLinkpointLayout.current.navChrome,
            screenKey = cockpitSubViewKey,
            useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
            inSplitPane = true,
        )
        if (ScreenSubViewRegistry.hasLiveShellConsumer(cockpitSubViewKey) && !suppressTopSubViewBar) {
            SubViewBarHost(
                host = host,
                screenKey = cockpitSubViewKey,
                hideOnLcars = false,
            )
            ThemedHorizontalDivider()
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(
                LocalCockpitDragEnabled provides true,
                LocalInSplitCockpitPane provides true,
            ) {
                when (selected) {
                    SplitCockpitPane.CHAT -> ChatScreen(host)
                    SplitCockpitPane.PEOPLE -> PeopleHubScreen(host)
                    SplitCockpitPane.INVENTORY -> InventoryScreen(host)
                    SplitCockpitPane.MAP -> MapScreen(host)
                    SplitCockpitPane.SEARCH -> GridSearchScreen(host)
                    SplitCockpitPane.OUTFITS -> OutfitsAppearanceScreen(host)
                    SplitCockpitPane.VOICE -> Box(Modifier.fillMaxSize().padding(LocalLinkpointDensity.current.listSpacing)) { VoiceControlsSheet(host = host) }
                    SplitCockpitPane.OBJECTS -> Box(Modifier.fillMaxSize().padding(LocalLinkpointDensity.current.listSpacing)) { AreaSearchPanel(host = host) }
                    SplitCockpitPane.PARCEL -> ParcelAdminScreen(host)
                    SplitCockpitPane.SOUND -> SoundScreen(host)
                }
            }
        }
    }
}

internal data class RootSplitCockpitPaneInsets(
    val isVerticalSplit: Boolean,
    val primaryConsumedEdge: WindowInsetsSides,
    val primaryOverlayInsets: PaddingValues,
    val secondaryOverlayPadding: PaddingValues,
    val secondarySafeAreaEdges: WindowInsetsSides,
    val secondaryConsumedSeamEdge: WindowInsetsSides,
    val primaryCoveredSafeAreaInsets: WindowInsets?,
)

@Composable
internal fun rememberRootSplitCockpitPaneInsets(
    splitMode: SplitCockpitMode,
): RootSplitCockpitPaneInsets {
    val overlayInsets = LocalShellOverlayInsets.current
    val layoutDirection = LocalLayoutDirection.current
    val overlayStart = overlayInsets.calculateStartPadding(layoutDirection)
    val overlayTop = overlayInsets.calculateTopPadding()
    val overlayEnd = overlayInsets.calculateEndPadding(layoutDirection)
    val overlayBottom = overlayInsets.calculateBottomPadding()
    val isVerticalSplit = splitMode == SplitCockpitMode.TABLETOP || splitMode == SplitCockpitMode.PORTRAIT_STACKED
    val primaryConsumedEdge = if (isVerticalSplit) WindowInsetsSides.Bottom else WindowInsetsSides.End
    val primaryOverlayInsets = if (isVerticalSplit) {
        PaddingValues(
            start = overlayStart,
            top = overlayTop,
            end = overlayEnd,
            bottom = 0.dp,
        )
    } else {
        PaddingValues(
            start = overlayStart,
            top = overlayTop,
            end = 0.dp,
            bottom = overlayBottom,
        )
    }
    val leadingPaneOnlyBottomDock =
        LocalShellLeadingPaneBottomDock.current && splitMode == SplitCockpitMode.BOOK
    val secondaryOverlayPadding = if (isVerticalSplit) {
        PaddingValues(
            start = overlayStart,
            top = 0.dp,
            end = overlayEnd,
            bottom = overlayBottom,
        )
    } else {
        PaddingValues(
            start = 0.dp,
            top = 0.dp,
            end = overlayEnd,
            bottom = if (leadingPaneOnlyBottomDock) 0.dp else overlayBottom,
        )
    }
    val secondarySafeAreaEdges = if (isVerticalSplit) {
        WindowInsetsSides.Start + WindowInsetsSides.End + WindowInsetsSides.Bottom
    } else {
        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End
    }
    val secondaryConsumedSeamEdge = if (isVerticalSplit) {
        WindowInsetsSides.Top
    } else {
        WindowInsetsSides.Start
    }
    var primaryCoveredSafeAreaSides: WindowInsetsSides? = null
    if (overlayTop > 0.dp) {
        primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Top) ?: WindowInsetsSides.Top
    }
    if (overlayStart > 0.dp) {
        primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Start) ?: WindowInsetsSides.Start
    }
    if (!isVerticalSplit && overlayBottom > 0.dp) {
        primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Bottom) ?: WindowInsetsSides.Bottom
    }
    val primaryCoveredSafeAreaInsets = primaryCoveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
    return RootSplitCockpitPaneInsets(
        isVerticalSplit = isVerticalSplit,
        primaryConsumedEdge = primaryConsumedEdge,
        primaryOverlayInsets = primaryOverlayInsets,
        secondaryOverlayPadding = secondaryOverlayPadding,
        secondarySafeAreaEdges = secondarySafeAreaEdges,
        secondaryConsumedSeamEdge = secondaryConsumedSeamEdge,
        primaryCoveredSafeAreaInsets = primaryCoveredSafeAreaInsets,
    )
}
