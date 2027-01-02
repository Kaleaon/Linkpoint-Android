package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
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
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedPopup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveFloaterGeometryPopoverBorder
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.shouldSuppressTonalSurfaceBorder
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal fun resolveSplitCockpitToolsTriggerBorder(
    look: ResolvedLook,
    borderColor: Color,
): BorderStroke? = if (shouldSuppressTonalSurfaceBorder(look = look, useDefaultBorder = true, border = null)) {
    null
} else {
    look.borderStroke(
        color = borderColor,
        width = look.controlBorderWidth,
    )
}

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

/**
 * Additional end-edge clearance requested by shell chrome anchored at the center-end of the
 * World viewport (such as the collapsed horizontal `split_cockpit_expand` chip in
 * `WIDE_HORIZONTAL` or `BOOK` modes) so right-docked World HUD side toolbar rails shift cleanly
 * inward without overlapping the expand chip.
 */
internal val LocalWorldHudExtraEndClearance = compositionLocalOf { 0.dp }

/**
 * Computes the extra end-edge HUD clearance required to keep right-docked World HUD side toolbar
 * rails clear of the collapsed horizontal `split_cockpit_expand` chip.
 *
 * Returns `0.dp` whenever Zen mode is active, split cockpit is unavailable or currently open, or
 * the split posture is not horizontal (`TABLETOP`, `PORTRAIT_STACKED`, `DESKTOP_FLOATERS`, `NONE`).
 */
internal fun resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
    isZen: Boolean,
    canSplit: Boolean,
    splitCockpitEnabled: Boolean,
    splitMode: SplitCockpitMode,
    textButtonHorizontalPadding: Dp,
    measuredExpandChipWidth: Dp = 0.dp,
): Dp {
    val isHorizontalSplit = splitMode == SplitCockpitMode.WIDE_HORIZONTAL ||
        splitMode == SplitCockpitMode.BOOK
    if (isZen || !canSplit || splitCockpitEnabled || !isHorizontalSplit) {
        return 0.dp
    }
    val chipWidth = maxOf(SPLIT_COCKPIT_EXPAND_CHIP_MIN_SIZE, measuredExpandChipWidth.coerceAtLeast(0.dp))
    return chipWidth + textButtonHorizontalPadding.coerceAtLeast(0.dp) + SPLIT_COCKPIT_EXPAND_HUD_GAP
}

/** Cockpit-only tools that do not have dedicated primary entries on the persistent wide rail. */
internal val COCKPIT_ONLY_TOOLS: List<SplitCockpitPane> = listOf(
    SplitCockpitPane.SEARCH,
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
 * Returns `(worldWeight, dockedPaneWeight)` for the split cockpit at [windowWidthDp].
 *
 * Widths at or above [WIDE_SPLIT_MIN_WIDTH_DP] (`840dp`) delegate to the canonical bounded
 * [resolveWideHorizontalSplitGeometry] resolver (`36%` target clamped to `[320dp, min(420dp, 50%)]`).
 * Narrower split viewports (e.g. portrait tablets) retain the `0.56f / 0.44f` vertical split weights.
 */
internal fun splitCockpitWeights(windowWidthDp: Dp): Pair<Float, Float> {
    if (windowWidthDp.value.isFinite() && windowWidthDp.value >= WIDE_SPLIT_MIN_WIDTH_DP) {
        val geometry = resolveWideHorizontalSplitGeometry(containerWidthDp = windowWidthDp.value)
        return geometry.primaryWeight to geometry.secondaryWeight
    }
    return SPLIT_COCKPIT_WORLD_WEIGHT to SPLIT_COCKPIT_DOCKED_WEIGHT
}

/**
 * Returns `(worldWeight, dockedPaneWeight)` for [windowClass], delegating `WIDE_HORIZONTAL`
 * viewports to [resolveWideHorizontalSplitGeometry] while preserving `0.56f / 0.44f` for
 * `PORTRAIT_STACKED`, `TABLETOP`, `BOOK`, and fallback postures.
 */
internal fun splitCockpitWeights(windowClass: LinkpointWindowClass): Pair<Float, Float> {
    if (windowClass.splitMode == SplitCockpitMode.WIDE_HORIZONTAL) {
        val geometry = resolveWideHorizontalSplitGeometry(containerWidthDp = windowClass.widthDp)
        return geometry.primaryWeight to geometry.secondaryWeight
    }
    return SPLIT_COCKPIT_WORLD_WEIGHT to SPLIT_COCKPIT_DOCKED_WEIGHT
}

/**
 * Resolves bounded post-rail split cockpit weights for [SplitCockpitMode.WIDE_HORIZONTAL] by
 * delegating to [resolveWideHorizontalSplitGeometry], accounting for any floating start rail
 * inset, divider thickness, and optional trailing rail width.
 *
 * Returns `baseWorldWeight to baseDockedWeight` unchanged for all other split modes or when
 * [containerWidthDp] cannot form a positive pane span.
 */
internal fun resolvePostRailSplitCockpitWeights(
    splitMode: SplitCockpitMode,
    containerWidthDp: Float,
    floatingStartInsetDp: Float,
    baseWorldWeight: Float = SPLIT_COCKPIT_WORLD_WEIGHT,
    baseDockedWeight: Float = SPLIT_COCKPIT_DOCKED_WEIGHT,
    dividerWidthDp: Float = 0f,
    trailingRailWidthDp: Float = 0f,
): Pair<Float, Float> {
    if (splitMode != SplitCockpitMode.WIDE_HORIZONTAL) {
        return baseWorldWeight to baseDockedWeight
    }
    val safeDivider = if (dividerWidthDp.isFinite()) dividerWidthDp.coerceAtLeast(0f) else 0f
    val safeTrailingRail = if (trailingRailWidthDp.isFinite()) trailingRailWidthDp.coerceAtLeast(0f) else 0f
    if (
        !containerWidthDp.isFinite() ||
        containerWidthDp <= 0f ||
        containerWidthDp - safeDivider - safeTrailingRail <= 0f
    ) {
        return baseWorldWeight to baseDockedWeight
    }
    val geometry = resolveWideHorizontalSplitGeometry(
        containerWidthDp = containerWidthDp,
        floatingStartInsetDp = floatingStartInsetDp,
        dividerWidthDp = safeDivider,
        trailingRailWidthDp = safeTrailingRail,
    )
    return geometry.primaryWeight to geometry.secondaryWeight
}

internal data class NonWorldSplitSizing(
    val primaryWeight: Float,
    val secondaryWeight: Float,
    val structuralPrimaryWeight: Float,
    val structuralSecondaryWeight: Float,
    val wideHorizontalSecondaryWidthDp: Dp?,
)

/**
 * Resolves live weights and optional bounded `WIDE_HORIZONTAL` secondary pane width
 * for [NonWorldSplitHost], accounting for the active divider thickness and trailing rail width.
 */
@Composable
internal fun rememberNonWorldSplitSizing(
    splitMode: SplitCockpitMode,
    containerWidthPx: Float,
    imeVisible: Boolean,
    primaryFocused: Boolean,
    secondaryFocused: Boolean,
    sidePaneVisible: Boolean,
): NonWorldSplitSizing {
    val density = LocalDensity.current
    val look = LocalLinkpointLook.current
    val dividerWidthDp = resolveThemedDividerStyle(
        look = look,
        style = ThemedDividerStyle.SINGLE,
        highContrast = look.highContrast,
    ).thickness.value
    val isPortraitStackedMode = splitMode == SplitCockpitMode.PORTRAIT_STACKED
    val useHeaderCollapse = splitMode == SplitCockpitMode.BOOK ||
        splitMode == SplitCockpitMode.TABLETOP ||
        isPortraitStackedMode ||
        splitMode == SplitCockpitMode.WIDE_HORIZONTAL
    val trailingRailWidthDp = if ((useHeaderCollapse && sidePaneVisible) || isPortraitStackedMode) 0f else 48f
    val containerWidthDp = if (containerWidthPx.isFinite() && containerWidthPx > 0f) {
        with(density) { containerWidthPx.toDp().value }
    } else {
        Float.NaN
    }
    if (splitMode == SplitCockpitMode.WIDE_HORIZONTAL && containerWidthDp.isFinite() && containerWidthDp > 0f) {
        val geometry = resolveWideHorizontalSplitGeometry(
            containerWidthDp = containerWidthDp,
            dividerWidthDp = dividerWidthDp,
            trailingRailWidthDp = trailingRailWidthDp,
        )
        return NonWorldSplitSizing(
            primaryWeight = geometry.primaryWeight,
            secondaryWeight = geometry.secondaryWeight,
            structuralPrimaryWeight = geometry.primaryWeight,
            structuralSecondaryWeight = geometry.secondaryWeight,
            wideHorizontalSecondaryWidthDp = geometry.secondaryWidthDp.takeIf { it > 0f }?.dp,
        )
    }
    val weights = resolveNonWorldSplitWeights(splitMode, imeVisible, primaryFocused, secondaryFocused)
    return NonWorldSplitSizing(
        primaryWeight = weights.primaryWeight,
        secondaryWeight = weights.secondaryWeight,
        structuralPrimaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
        structuralSecondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
        wideHorizontalSecondaryWidthDp = null,
    )
}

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
    SplitCockpitPane.SEARCH, SplitCockpitPane.SOUND -> null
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

    SplitCockpitPane.SOUND -> ScreenSubViewRegistry.SCREEN_SOUND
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
    onPopOutToWindow: (() -> Unit)? = null,
    isStackedVertical: Boolean = LocalWindowPosture.current.isTabletop,
    focusRequestNonce: Int = 0,
    onReturnFocusToViewport: (() -> Unit)? = null,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val performUiAudio = rememberUiAudioPerformer()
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
        compactHeightScrollAdaptive = false,
        bodyPaddingOverride = PaddingValues(0.dp),
        bodySpacingOverride = 0.dp,
        headerActions = {
            val headerContentTint = LocalContentColor.current
            val toolsCd = stringResource(R.string.shell_root_split_cockpit_tools_cd)
            val toolsLabel = stringResource(FeatureWorldToolsR.string.shell_root_split_cockpit_tools)
            Box {
                ThemedSurface(
                    onClick = {
                        toolsMenuExpanded = true
                    },
                    shape = look.chipShape,
                    containerColor = cs.themedSurfaceTint(headerContentTint, alpha = 0.12f),
                    contentColor = headerContentTint,
                    border = resolveSplitCockpitToolsTriggerBorder(
                        look = look,
                        borderColor = cs.themedBorderTint(headerContentTint, alpha = 0.45f),
                    ),
                    useDefaultBorder = false,
                    applySurfaceTreatment = false,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .minimumInteractiveComponentSize()
                        .focusRequester(toolsTriggerFocusRequester)
                        .clip(look.chipShape)
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = toolsCd
                        }
                        .linkpointExpandableState(
                            expanded = toolsMenuExpanded,
                            expandedStateLabel = stringResource(UiComponentsR.string.a11y_state_expanded),
                            collapsedStateLabel = stringResource(UiComponentsR.string.a11y_state_collapsed),
                        )
                        .testTag("split_cockpit_tools_menu_trigger"),
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        ),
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
                            border = resolveFloaterGeometryPopoverBorder(look, glassEnabled = LocalGlassEffectsEnabled.current),
                            modifier = Modifier
                                .widthIn(min = 188.dp, max = 240.dp)
                                .accessibleOverlayPane(toolsCd)
                                .testTag("split_cockpit_tools_menu"),
                        ) {
                            Column(
                                modifier = Modifier
                                    .width(IntrinsicSize.Max)
                                    .padding(vertical = LocalLinkpointDensity.current.microSpacing)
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
                                    ThemedDropdownMenuItem(
                                        text = {
                                            Text(
                                                text = displayPaneLabel,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        onClick = {
                                            toolsMenuExpanded = false
                                            onSelect(pane)
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = pane.icon,
                                                contentDescription = null,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        },
                                        trailingIcon = if (isSelected) {
                                            {
                                                Icon(
                                                    imageVector = LinkpointIcons.Status.Confirm,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        selected = isSelected,
                                        sound = UiInteractionSound.TAB_SWITCH,
                                        modifier = Modifier
                                            .semantics { role = Role.Tab }
                                            .testTag("split_pane_tab_${pane.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (onPopOutToWindow != null) {
                ThemedIconButton(
                    onClick = {
                        performUiAudio(UiInteractionSound.TAB_SWITCH)
                        onPopOutToWindow()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("split_cockpit_pop_out_window"),
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Layout.BringToFront,
                        contentDescription = stringResource(
                            R.string.companion_window_pop_out_cd,
                            selectedLabel,
                        ),
                        tint = headerContentTint,
                        modifier = Modifier.size(18.dp),
                    )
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
                        imageVector = LinkpointIcons.Action.OpenExternal,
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
        SplitCockpitPaneBody(
            host = host,
            selected = selected,
            isStackedVertical = isStackedVertical,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Shared body for both the docked [AdaptiveSplitCockpitPane] and torn-off [app.linkpoint.viewer.CompanionPaneActivity]
 * windows so all 9 [SplitCockpitPane] destinations render identically with live [SubViewBarHost] wiring.
 */
@Composable
internal fun SplitCockpitPaneBody(
    host: ViewerHost,
    selected: SplitCockpitPane,
    isStackedVertical: Boolean,
    modifier: Modifier = Modifier,
) {
    val activePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
    val cockpitSubViewKey = resolveSplitCockpitSubViewKey(
        pane = selected,
        activePeopleHubTab = activePeopleHubTab,
    )
    val imeVisible = rememberEffectiveImeVisible()
    val suppressTopSubViewBar = (isStackedVertical && imeVisible) || shouldSuppressTopSubViewBar(
        navChrome = LocalLinkpointLayout.current.navChrome,
        screenKey = cockpitSubViewKey,
        useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
        inSplitPane = true,
    )
    Column(modifier = modifier.fillMaxWidth()) {
        if (ScreenSubViewRegistry.hasLiveShellConsumer(cockpitSubViewKey) && !suppressTopSubViewBar) {
            SubViewBarHost(
                host = host,
                screenKey = cockpitSubViewKey,
                modifier = if (isStackedVertical) {
                    Modifier.padding(horizontal = LocalLinkpointLook.current.densityTokens.listSpacing)
                } else {
                    Modifier
                },
                hideOnLcars = false,
                compact = isStackedVertical,
            )
            ThemedHorizontalDivider()
        }
        val hostedCockpitSubViewKey = cockpitSubViewKey?.takeIf {
            ScreenSubViewRegistry.hasLiveShellConsumer(it) && !suppressTopSubViewBar
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(
                LocalCockpitDragEnabled provides true,
                LocalInSplitCockpitPane provides true,
                LocalShellHostedSubViewKey provides hostedCockpitSubViewKey,
            ) {
                when (selected) {
                    SplitCockpitPane.CHAT -> ChatScreen(host)
                    SplitCockpitPane.PEOPLE -> PeopleHubScreen(host)
                    SplitCockpitPane.INVENTORY -> InventoryScreen(host)
                    SplitCockpitPane.MAP -> MapScreen(host)
                    SplitCockpitPane.SEARCH -> GridSearchScreen(host)
                    SplitCockpitPane.OUTFITS -> OutfitsAppearanceScreen(host)
                    SplitCockpitPane.OBJECTS -> Box(Modifier.fillMaxSize().padding(LocalLinkpointDensity.current.listSpacing)) { AreaSearchPanel(host = host) }
                    SplitCockpitPane.PARCEL -> ParcelAdminScreen(host)
                    SplitCockpitPane.SOUND -> SoundScreen(host)
                }
            }
        }
    }
}
