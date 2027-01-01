package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.ChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.PanelDividerRule
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberThemedChromeSurfaceDecoration
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

internal const val NON_WORLD_SPLIT_PRIMARY_WEIGHT = 0.56f
internal const val NON_WORLD_SPLIT_SECONDARY_WEIGHT = 0.44f
internal const val PERSISTENT_BOTH_HORIZONTAL_MIN_WIDTH_DP = 520f
internal const val PERSISTENT_WIDE_HEADER_MIN_WIDTH_DP = 600f
internal const val PERSISTENT_BOTH_VERTICAL_RADAR_MIN_HEIGHT_DP = 180f
internal const val PERSISTENT_BOTH_VERTICAL_SCROLL_THRESHOLD_DP = 360f

private val RULED_CARD_DETAIL_INSPECTOR_DESTINATIONS: Set<NavDestination> = setOf(
    NavDestination.CHAT,
    NavDestination.INVENTORY,
    NavDestination.OUTFITS,
    NavDestination.OBJECTS,
    NavDestination.PARCEL,
    NavDestination.TRANSACTIONS,
    NavDestination.MUTE_LIST,
)

/**
 * Returns whether the split-host summary bar should emit its own [ThemedHorizontalDivider].
 *
 * Packs using [CardStyle.RULE] or [CardStyle.QUIET] omit the host divider when the active detail
 * inspector opens with a ruled [ThemedCard] (so the summary bar and first card do not stack two
 * adjacent horizontal rules). Non-rule/non-quiet packs, hydrating skeleton states, and non-card
 * fallback destinations keep the host divider.
 */
internal fun shouldShowNonWorldDetailSummaryDivider(
    cardStyle: CardStyle,
    destination: NavDestination,
    isDetailHydrating: Boolean,
): Boolean {
    if (cardStyle != CardStyle.RULE && cardStyle != CardStyle.QUIET) return true
    if (isDetailHydrating) return true
    return destination !in RULED_CARD_DETAIL_INSPECTOR_DESTINATIONS
}

internal fun resolveNonWorldSplitHingeChevronIndex(destination: NavDestination): Int = StargateChevronSector.forDestination(destination).chevronIndex

internal fun resolvePersistentRadarMapChevronIndex(mode: PersistentSidePaneMode): Int = when (mode) {
    PersistentSidePaneMode.BOTH -> 0
    PersistentSidePaneMode.RADAR -> 1
    PersistentSidePaneMode.MAP -> 2
}

internal fun resolveNonWorldSplitToggleFrameStyle(navChrome: NavChrome): ChamferedContainerFrameStyle = resolveChamferedContainerFrameStyle(
    navChrome = navChrome,
    role = ChamferedContainerFrameRole.NON_WORLD_SPLIT_TOGGLE,
)

internal fun resolveNonWorldSplitToggleShape(navChrome: NavChrome): Shape = resolveNonWorldSplitToggleFrameStyle(navChrome).shape

internal fun resolveFrostedSplitChrome(
    pack: LayoutPack,
    glassEnabled: Boolean,
    highContrast: Boolean,
): Boolean = resolveChromeSurfaceDecorationKind(
    pack = pack,
    glassEnabled = glassEnabled,
    highContrast = highContrast,
) == ChromeSurfaceDecorationKind.FROSTED

internal fun resolveNonWorldSplitHingeSpacerColor(
    navChrome: NavChrome,
    highContrast: Boolean,
): Color = if (navChrome == NavChrome.PSP_XMB && !highContrast) {
    Color.Transparent
} else {
    Color.Unspecified
}

internal fun resolveNonWorldSplitArtDecoStyle(
    navChrome: NavChrome,
    metallic: MetallicEffect?,
    fallbackAccent: Color,
    surfaceBackground: Color,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
): ArtDecoMetallicStyle? = if (navChrome == NavChrome.LEFT_RAIL) {
    resolveArtDecoMetallicStyle(
        metallic = metallic,
        fallbackAccent = fallbackAccent,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
        surfaceBackground = surfaceBackground,
    )
} else {
    null
}

/**
 * Resolves live primary/secondary pane weights for [NonWorldSplitHost], delegating
 * `WIDE_HORIZONTAL` splits with a positive [containerWidthDp] to [resolveWideHorizontalSplitGeometry]
 * and delegating all other postures to [resolveSplitPaneWeights].
 */
internal fun resolveNonWorldSplitWeights(
    splitMode: SplitCockpitMode,
    imeVisible: Boolean,
    primaryFocused: Boolean,
    secondaryFocused: Boolean,
    containerWidthDp: Float = Float.NaN,
    dividerWidthDp: Float = 0f,
    trailingRailWidthDp: Float = 0f,
): SplitPaneWeights {
    if (splitMode == SplitCockpitMode.WIDE_HORIZONTAL && containerWidthDp.isFinite() && containerWidthDp > 0f) {
        val geometry = resolveWideHorizontalSplitGeometry(
            containerWidthDp = containerWidthDp,
            dividerWidthDp = dividerWidthDp,
            trailingRailWidthDp = trailingRailWidthDp,
        )
        return SplitPaneWeights(
            primaryWeight = geometry.primaryWeight,
            secondaryWeight = geometry.secondaryWeight,
        )
    }
    return resolveSplitPaneWeights(
        splitMode = splitMode,
        imeVisible = imeVisible,
        primaryFocused = primaryFocused,
        secondaryFocused = secondaryFocused,
        defaultPrimaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
        defaultSecondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
    )
}

private fun resolveNonWorldSecondarySafeAreaEdges(
    isVerticalSplit: Boolean,
    imeVisible: Boolean,
): WindowInsetsSides = when {
    isVerticalSplit && imeVisible -> WindowInsetsSides.Start + WindowInsetsSides.End
    isVerticalSplit -> WindowInsetsSides.Start + WindowInsetsSides.End + WindowInsetsSides.Bottom
    imeVisible -> WindowInsetsSides.Top + WindowInsetsSides.End
    else -> WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End
}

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

    fun previous(): PersistentSidePaneMode = when (this) {
        BOTH -> MAP
        RADAR -> BOTH
        MAP -> RADAR
    }
}

/** Destinations that host a contextual two-pane detail inspector on wide/foldable layouts. */
internal val NON_WORLD_DETAIL_DESTINATIONS: Set<NavDestination> = setOf(
    NavDestination.CHAT,
    NavDestination.INVENTORY,
    NavDestination.RADAR,
    NavDestination.OUTFITS,
    NavDestination.OBJECTS,
    NavDestination.PARCEL,
    NavDestination.TRANSACTIONS,
    NavDestination.MUTE_LIST,
)

/** Returns `true` when [this] destination renders a contextual detail pane in the 56/44 split. */
internal fun NavDestination.isDetailSplitDestination(): Boolean = this in NON_WORLD_DETAIL_DESTINATIONS

/**
 * Resolves the effective split destination for [destination], mapping detail-aware
 * [NavDestination.MORE] subscreens to their canonical detail destination and mapping the People
 * hub Nearby tab ([NavDestination.FRIENDS] + [PeopleHubTab.NEARBY]) to [NavDestination.RADAR] so
 * [NonWorldSplitHost] mounts the matching [NonWorldDetailSidePane] inspector or Map-only side pane.
 *
 * The More hub (`activeMoreSubscreen == null`), all non-detail More subscreens, and all non-Nearby
 * People hub tabs resolve back to their base destination so they continue rendering
 * [PersistentRadarMapPane].
 */
internal fun resolveEffectiveSplitDestination(
    destination: NavDestination,
    activeMoreSubscreen: String?,
    activePeopleHubTab: String? = null,
): NavDestination {
    if (destination == NavDestination.FRIENDS &&
        PeopleHubTab.NEARBY.name.equals(activePeopleHubTab, ignoreCase = true)
    ) {
        return NavDestination.RADAR
    }
    if (destination != NavDestination.MORE) return destination
    val normalized = MoreScreen.entries.firstOrNull { it.name.equals(activeMoreSubscreen, ignoreCase = true) }
    return when (normalized) {
        MoreScreen.INVENTORY -> NavDestination.INVENTORY
        MoreScreen.OUTFITS -> NavDestination.OUTFITS
        MoreScreen.AREA_SEARCH -> NavDestination.OBJECTS
        MoreScreen.PARCEL -> NavDestination.PARCEL
        MoreScreen.TRANSACTIONS -> NavDestination.TRANSACTIONS
        MoreScreen.BLOCKED -> NavDestination.MUTE_LIST
        else -> NavDestination.MORE
    }
}

/**
 * Resolves the active split mode for non-world destinations from the centralized
 * [LinkpointWindowClass] and the post-rail [containerWidthDp].
 */
internal fun resolveNonWorldSplitMode(
    windowClass: LinkpointWindowClass,
    containerWidthDp: Float = windowClass.widthDp,
): SplitCockpitMode = if (windowClass.allowNonWorldSplit) {
    resolveSplitCockpitMode(
        windowClass = windowClass,
        desktopFloatersEnabled = false,
        containerWidthDp = containerWidthDp,
    )
} else {
    SplitCockpitMode.NONE
}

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
 * Returns the complementary default [PersistentSidePaneMode] for [destination].
 *
 * [NavDestination.CHAT], [NavDestination.FRIENDS], and [NavDestination.RADAR] default to
 * [PersistentSidePaneMode.MAP] so wide Chat and People panes do not duplicate Radar by default;
 * [NavDestination.MAP] defaults to [PersistentSidePaneMode.RADAR].
 */
internal fun complementaryDefaultSidePaneModeFor(
    destination: NavDestination,
): PersistentSidePaneMode? = when (destination) {
    NavDestination.CHAT, NavDestination.FRIENDS, NavDestination.RADAR -> PersistentSidePaneMode.MAP
    NavDestination.MAP -> PersistentSidePaneMode.RADAR
    else -> null
}

/**
 * Returns the allowed [PersistentSidePaneMode] options for [destination].
 *
 * On [NavDestination.RADAR] and [NavDestination.MAP], only the complementary spatial view is
 * permitted so the secondary pane never duplicates the primary screen.
 */
internal fun allowedSidePaneModesFor(
    destination: NavDestination,
): List<PersistentSidePaneMode> = when (destination) {
    NavDestination.RADAR -> listOf(PersistentSidePaneMode.MAP)

    NavDestination.MAP -> listOf(PersistentSidePaneMode.RADAR)

    else -> listOf(
        PersistentSidePaneMode.BOTH,
        PersistentSidePaneMode.RADAR,
        PersistentSidePaneMode.MAP,
    )
}

/**
 * Cycles [currentMode] to the next mode allowed for [destination].
 */
internal fun nextAllowedSidePaneMode(
    destination: NavDestination,
    currentMode: PersistentSidePaneMode,
): PersistentSidePaneMode {
    val allowed = allowedSidePaneModesFor(destination)
    val currentIndex = allowed.indexOf(currentMode)
    return if (currentIndex >= 0) {
        allowed[(currentIndex + 1) % allowed.size]
    } else {
        allowed.first()
    }
}

/**
 * Cycles [currentMode] to the previous mode allowed for [destination].
 */
internal fun previousAllowedSidePaneMode(
    destination: NavDestination,
    currentMode: PersistentSidePaneMode,
): PersistentSidePaneMode {
    val allowed = allowedSidePaneModesFor(destination)
    val currentIndex = allowed.indexOf(currentMode)
    return if (currentIndex >= 0) {
        allowed[(currentIndex - 1 + allowed.size) % allowed.size]
    } else {
        allowed.first()
    }
}

/**
 * Resolves the effective [PersistentSidePaneMode] for [destination], applying the complementary
 * default on [NavDestination.RADAR] and [NavDestination.MAP] and clamping to
 * [allowedSidePaneModesFor] so the side pane never duplicates the primary screen.
 */
internal fun resolveEffectiveSidePaneMode(
    destination: NavDestination,
    paneMode: PersistentSidePaneMode,
    hasExplicitModeForDestination: Boolean,
): PersistentSidePaneMode {
    val allowed = allowedSidePaneModesFor(destination)
    val candidate = if (hasExplicitModeForDestination) {
        paneMode
    } else {
        complementaryDefaultSidePaneModeFor(destination) ?: paneMode
    }
    return if (candidate in allowed) candidate else allowed.first()
}

/**
 * Returns `true` when the switchable Radar/Map secondary pane is visible for [destination] in a
 * non-world split layout using the post-rail [containerWidthDp] (all 11 non-world destinations
 * whenever split mode is active and the side pane is expanded).
 */
internal fun isSwitchableSecondaryPaneVisible(
    destination: NavDestination,
    windowClass: LinkpointWindowClass,
    containerWidthDp: Float,
    sidePaneVisible: Boolean,
): Boolean = destination != NavDestination.WORLD &&
    sidePaneVisible &&
    resolveNonWorldSplitMode(
        windowClass = windowClass,
        containerWidthDp = containerWidthDp,
    ) != SplitCockpitMode.NONE

/**
 * Returns `true` when the persistent Radar/Map side pane is visible and cycleable via keyboard
 * shortcuts (e.g. Ctrl+K) for [destination], after resolving detail-aware More subscreens and the
 * People hub Nearby tab.
 */
internal fun isPersistentRadarMapPaneVisible(
    destination: NavDestination,
    postRailSplitState: RootPostRailSplitState,
    sidePaneVisible: Boolean,
    activeMoreSubscreen: String? = null,
    activePeopleHubTab: String? = null,
): Boolean {
    val effectiveDestination = resolveEffectiveSplitDestination(
        destination = destination,
        activeMoreSubscreen = activeMoreSubscreen,
        activePeopleHubTab = activePeopleHubTab,
    )
    return !effectiveDestination.isDetailSplitDestination() &&
        allowedSidePaneModesFor(effectiveDestination).size > 1 &&
        isSwitchableSecondaryPaneVisible(
            destination = effectiveDestination,
            windowClass = postRailSplitState.windowClass,
            containerWidthDp = postRailSplitState.containerWidthDp,
            sidePaneVisible = sidePaneVisible,
        )
}

/** Result of cycling the persistent side-pane mode for a non-world split destination. */
internal data class PersistentSidePaneCycleResult(
    val paneMode: PersistentSidePaneMode,
    val explicitSidePaneModeDestination: NavDestination?,
)

/**
 * Advances or reverses [paneMode] across [allowedSidePaneModesFor] the resolved effective split
 * destination. When the effective destination permits at most one mode (such as [NavDestination.RADAR]
 * or People hub Nearby), returns [paneMode] and [explicitSidePaneModeDestination] unchanged.
 */
internal fun cyclePersistentSidePane(
    destination: NavDestination,
    paneMode: PersistentSidePaneMode,
    explicitSidePaneModeDestination: NavDestination?,
    reverse: Boolean = false,
    activeMoreSubscreen: String? = null,
    activePeopleHubTab: String? = null,
): PersistentSidePaneCycleResult {
    val effectiveDestination = resolveEffectiveSplitDestination(
        destination = destination,
        activeMoreSubscreen = activeMoreSubscreen,
        activePeopleHubTab = activePeopleHubTab,
    )
    if (allowedSidePaneModesFor(effectiveDestination).size <= 1) {
        return PersistentSidePaneCycleResult(
            paneMode = paneMode,
            explicitSidePaneModeDestination = explicitSidePaneModeDestination,
        )
    }
    val currentEffectiveMode = resolveEffectiveSidePaneMode(
        destination = effectiveDestination,
        paneMode = paneMode,
        hasExplicitModeForDestination = explicitSidePaneModeDestination == effectiveDestination,
    )
    val nextMode = if (reverse) {
        previousAllowedSidePaneMode(
            destination = effectiveDestination,
            currentMode = currentEffectiveMode,
        )
    } else {
        nextAllowedSidePaneMode(
            destination = effectiveDestination,
            currentMode = currentEffectiveMode,
        )
    }
    return PersistentSidePaneCycleResult(
        paneMode = nextMode,
        explicitSidePaneModeDestination = effectiveDestination,
    )
}

/**
 * Resolves the active split mode for non-world destinations.
 *
 * Tabletop-posture foldables activate a vertical hinge-aligned split; book-posture foldables
 * (including `600..839.dp`) and wide landscape/square flat viewports (`>= 840.dp` wide and
 * `>= 480.dp` tall) activate a horizontal split; flat portrait tablets (`>= 768.dp x >= 900.dp`)
 * below `840.dp` activate [SplitCockpitMode.PORTRAIT_STACKED].
 * Compact-height landscape phones (`< 480.dp` tall) and narrow phone layouts (`< 600.dp`) remain
 * single-pane.
 */
internal fun resolveNonWorldSplitMode(
    availWidthDp: Float,
    posture: WindowPostureState,
    availHeightDp: Float = COMPACT_HEIGHT_MIN_DP,
): SplitCockpitMode = resolveNonWorldSplitMode(
    classifyLinkpointWindowClass(
        widthDp = availWidthDp,
        heightDp = availHeightDp,
        posture = posture,
    ),
)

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
    sidePaneVisible: Boolean = false,
    onToggleSidePaneVisible: () -> Unit = {},
    selectionState: NonWorldSplitSelectionState = remember { NonWorldSplitSelectionState() },
    hasExplicitPaneMode: Boolean? = null,
    activeMoreSubscreen: String? = null,
    activePeopleHubTab: String? = null,
    primaryContent: @Composable () -> Unit,
) {
    val observedActivePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
    val effectiveDestination = resolveEffectiveSplitDestination(
        destination = destination,
        activeMoreSubscreen = activeMoreSubscreen,
        activePeopleHubTab = activePeopleHubTab ?: observedActivePeopleHubTab,
    )
    val dualPaneInventoryEnabled by host.inventoryPaneCoordinator.dualPaneEnabled.collectAsStateWithLifecycle()
    val isDualPaneInventoryActive = splitMode != SplitCockpitMode.NONE &&
        effectiveDestination == NavDestination.INVENTORY &&
        sidePaneVisible &&
        dualPaneInventoryEnabled
    val canToggleDualPaneInventory = splitMode != SplitCockpitMode.NONE &&
        effectiveDestination == NavDestination.INVENTORY
    val inventoryHostContext = createNonWorldInventoryHostContext(
        host = host,
        canToggleDualPaneInventory = canToggleDualPaneInventory,
        isDualPaneInventoryActive = isDualPaneInventoryActive,
        sidePaneVisible = sidePaneVisible,
        onToggleSidePaneVisible = onToggleSidePaneVisible,
    )
    val isBookMode = splitMode == SplitCockpitMode.BOOK
    val isTabletopMode = splitMode == SplitCockpitMode.TABLETOP
    val isPortraitStackedMode = splitMode == SplitCockpitMode.PORTRAIT_STACKED
    val isVerticalSplit = isTabletopMode || isPortraitStackedMode
    val useCompactSplitChrome = isBookMode || isTabletopMode || isPortraitStackedMode
    val useHeaderCollapse = useCompactSplitChrome || splitMode == SplitCockpitMode.WIDE_HORIZONTAL
    val headerCollapseAction = if (useHeaderCollapse && sidePaneVisible) onToggleSidePaneVisible else null
    val headerCollapseIcon: ImageVector =
        if (isVerticalSplit) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronRight
    val imeVisible = rememberImeVisible()
    val isPortraitStackedImeActive = isPortraitStackedMode && imeVisible
    val secondarySafeAreaEdges = resolveNonWorldSecondarySafeAreaEdges(isVerticalSplit, imeVisible)
    var primaryPaneHasFocus by remember { mutableStateOf(false) }
    var secondaryPaneHasFocus by remember { mutableStateOf(false) }
    val splitSizing = rememberNonWorldSplitSizing(
        splitMode,
        containerWidthPx,
        imeVisible,
        primaryPaneHasFocus,
        secondaryPaneHasFocus,
        sidePaneVisible,
    )
    val isSecondaryPaneVisible = splitMode != SplitCockpitMode.NONE && sidePaneVisible
    val isSplitDetailActive = isSecondaryPaneVisible &&
        !isDualPaneInventoryActive &&
        effectiveDestination.isDetailSplitDestination()
    SideEffect {
        selectionState.isSplitSecondaryPaneVisible = isSecondaryPaneVisible
        selectionState.isSplitDetailPaneActive = isSplitDetailActive
    }
    val wrappedPrimaryContent: @Composable () -> Unit = {
        CompositionLocalProvider(
            LocalNonWorldSplitSelection provides selectionState,
            LocalInventoryHostContext provides inventoryHostContext,
        ) {
            primaryContent()
        }
    }
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val isStargate = pack.navChrome == NavChrome.STARGATE_COMMAND
    val isCyberpunk = pack.navChrome == NavChrome.CYBERPUNK
    val isArtDeco = pack.navChrome == NavChrome.LEFT_RAIL
    val useFrostedChrome = resolveFrostedSplitChrome(
        pack = pack,
        glassEnabled = glassEnabled,
        highContrast = look.highContrast,
    )
    val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
    val stargateColors = if (isStargate) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = cs.primary,
            surfaceBackground = look.panelSurface,
            highContrast = effectiveHighContrast,
        )
    } else {
        null
    }
    val cyberpunkColors = if (isCyberpunk) {
        cyberpunkTacticalColors(
            colorScheme = cs,
            accentColor = cs.primary,
            surfaceBackground = look.panelSurface,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val artDecoStyle = resolveNonWorldSplitArtDecoStyle(
        navChrome = pack.navChrome,
        metallic = lp.metallic,
        fallbackAccent = cs.primary,
        surfaceBackground = look.panelSurface,
        reducedMotion = reducedMotion,
        highContrast = look.highContrast,
    )
    var localExplicitMode by remember(effectiveDestination) { mutableStateOf(false) }
    var lastObservedPaneMode by remember(effectiveDestination) { mutableStateOf(paneMode) }
    if (hasExplicitPaneMode == null && paneMode != lastObservedPaneMode) {
        lastObservedPaneMode = paneMode
        localExplicitMode = true
    }
    val effectiveHasExplicitMode = hasExplicitPaneMode ?: localExplicitMode
    val effectivePaneMode = resolveEffectiveSidePaneMode(
        destination = effectiveDestination,
        paneMode = paneMode,
        hasExplicitModeForDestination = effectiveHasExplicitMode,
    )
    val handleCyclePaneMode: () -> Unit = {
        val allowed = allowedSidePaneModesFor(effectiveDestination)
        if (allowed.size > 1) {
            if (hasExplicitPaneMode != null) {
                onCyclePaneMode()
            } else {
                val nextMode = nextAllowedSidePaneMode(effectiveDestination, effectivePaneMode)
                localExplicitMode = true
                lastObservedPaneMode = nextMode
                if (paneMode == effectivePaneMode) {
                    onCyclePaneMode()
                } else {
                    onSelectPaneMode(nextMode)
                }
            }
        }
    }
    val handleSelectPaneMode: (PersistentSidePaneMode) -> Unit = { selected ->
        if (selected in allowedSidePaneModesFor(effectiveDestination)) {
            if (hasExplicitPaneMode == null) {
                localExplicitMode = true
                lastObservedPaneMode = selected
            }
            onSelectPaneMode(selected)
        }
    }

    val sidePaneToggleRail: @Composable () -> Unit = {
        val railBackground = if (isStargate || isCyberpunk || isArtDeco) look.panelSurface else cs.surfaceContainerLow
        val toggleFrameStyle = resolveNonWorldSplitToggleFrameStyle(navChrome = pack.navChrome)
        val toggleShape = toggleFrameStyle.shape
        val railSurfaceModifier = if (useFrostedChrome) {
            Modifier.rememberThemedChromeSurfaceDecoration(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                glassAlpha = 0.82f,
                cornerRadius = 0.dp,
                bottomCornerRadius = 0.dp,
                drawRim = false,
                glassEnabled = true,
                cornerRadii = SurfaceCornerRadii.Zero,
            )
        } else {
            Modifier
                .clip(toggleShape)
                .background(railBackground, toggleShape)
        }
        val railFrameModifier = when {
            stargateColors != null -> Modifier.stargateTacticalFrame(
                borderColor = stargateColors.border,
                chevronColor = stargateColors.chevronActive,
                chamferSize = toggleFrameStyle.chamferSize,
                showChevronNotches = false,
                highContrast = effectiveHighContrast,
            )

            isCyberpunk -> Modifier.cyberpunkTacticalFrameForSurface(
                accentColor = cs.primary,
                containerColor = railBackground,
                colorScheme = cs,
                cutSize = toggleFrameStyle.chamferSize,
                showTopEdgeTicks = false,
                highContrast = look.highContrast,
            )

            artDecoStyle != null -> Modifier.artDecoSteppedFrame(style = artDecoStyle)

            else -> Modifier
        }
        val railToggleSound = if (sidePaneVisible) {
            UiInteractionSound.DRAWER_CLOSE
        } else {
            UiInteractionSound.DRAWER_OPEN
        }
        Box(
            modifier = Modifier
                .width(48.dp)
                .fillMaxHeight()
                .then(railSurfaceModifier)
                .then(railFrameModifier)
                .themedAudioClickable(drawBorder = false, role = Role.Button, sound = railToggleSound) { onToggleSidePaneVisible() }
                .linkpointExpandableState(
                    expanded = sidePaneVisible,
                    expandedStateLabel = stringResource(R.string.a11y_state_expanded),
                    collapsedStateLabel = stringResource(R.string.a11y_state_collapsed),
                )
                .testTag("non_world_side_pane_toggle"),
            contentAlignment = Alignment.Center,
        ) {
            FrostedBackdropScope(
                active = useFrostedChrome,
                containerTint = cs.surfaceContainerHigh,
                rawContentColor = look.liquidGlassForeground,
                glassAlpha = 0.82f,
                refractionStrength = 0.95f,
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    if (stargateColors != null) {
                        StargateChevronTelemetryAccent(
                            activeIndex = if (sidePaneVisible) 2 else 0,
                            chevronCount = 3,
                            accentColor = contentCs.primary,
                            surfaceBackground = railBackground,
                            modifier = Modifier
                                .width(32.dp)
                                .height(5.dp)
                                .testTag("non_world_split_stargate_chevron_accent"),
                        )
                    }
                    Icon(
                        imageVector = if (sidePaneVisible) {
                            LinkpointIcons.Nav.ChevronRight
                        } else {
                            LinkpointIcons.Nav.ChevronLeft
                        },
                        contentDescription = stringResource(
                            if (sidePaneVisible) {
                                R.string.shell_side_pane_hide
                            } else {
                                R.string.shell_side_pane_show
                            },
                        ),
                        tint = if (useFrostedChrome) {
                            LocalContentColor.current
                        } else {
                            stargateColors?.labelColor
                                ?: cyberpunkColors?.labelColor
                                ?: artDecoStyle?.solidColor
                                ?: contentCs.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }

    val sidePaneToggleBar: @Composable () -> Unit = {
        val barBackground = if (isStargate || isCyberpunk || isArtDeco) look.panelSurface else cs.surfaceContainerLow
        val toggleFrameStyle = resolveNonWorldSplitToggleFrameStyle(navChrome = pack.navChrome)
        val toggleShape = toggleFrameStyle.shape
        val barSurfaceModifier = if (useFrostedChrome) {
            Modifier.rememberThemedChromeSurfaceDecoration(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                glassAlpha = 0.82f,
                cornerRadius = 0.dp,
                bottomCornerRadius = 0.dp,
                drawRim = false,
                glassEnabled = true,
                cornerRadii = SurfaceCornerRadii.Zero,
            )
        } else {
            Modifier
                .clip(toggleShape)
                .background(barBackground, toggleShape)
        }
        val barFrameModifier = when {
            stargateColors != null -> Modifier.stargateTacticalFrame(
                borderColor = stargateColors.border,
                chevronColor = stargateColors.chevronActive,
                chamferSize = toggleFrameStyle.chamferSize,
                showChevronNotches = false,
                highContrast = effectiveHighContrast,
            )

            isCyberpunk -> Modifier.cyberpunkTacticalFrameForSurface(
                accentColor = cs.primary,
                containerColor = barBackground,
                colorScheme = cs,
                cutSize = toggleFrameStyle.chamferSize,
                showTopEdgeTicks = false,
                highContrast = look.highContrast,
            )

            artDecoStyle != null -> Modifier.artDecoSteppedFrame(style = artDecoStyle)

            else -> Modifier
        }
        val barToggleSound = if (sidePaneVisible) {
            UiInteractionSound.DRAWER_CLOSE
        } else {
            UiInteractionSound.DRAWER_OPEN
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .then(barSurfaceModifier)
                .then(barFrameModifier)
                .themedAudioClickable(drawBorder = false, role = Role.Button, sound = barToggleSound) { onToggleSidePaneVisible() }
                .linkpointExpandableState(
                    expanded = sidePaneVisible,
                    expandedStateLabel = stringResource(R.string.a11y_state_expanded),
                    collapsedStateLabel = stringResource(R.string.a11y_state_collapsed),
                )
                .testTag("non_world_side_pane_toggle"),
            contentAlignment = Alignment.Center,
        ) {
            FrostedBackdropScope(
                active = useFrostedChrome,
                containerTint = cs.surfaceContainerHigh,
                rawContentColor = look.liquidGlassForeground,
                glassAlpha = 0.82f,
                refractionStrength = 0.95f,
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    if (stargateColors != null) {
                        StargateChevronTelemetryAccent(
                            activeIndex = if (sidePaneVisible) 2 else 0,
                            chevronCount = 3,
                            accentColor = frostedCs.primary,
                            surfaceBackground = barBackground,
                            modifier = Modifier
                                .width(32.dp)
                                .height(5.dp)
                                .testTag("non_world_split_stargate_chevron_accent"),
                        )
                    }
                    Icon(
                        imageVector = if (sidePaneVisible) {
                            LinkpointIcons.Nav.ChevronDown
                        } else {
                            LinkpointIcons.Nav.ChevronUp
                        },
                        contentDescription = stringResource(
                            if (sidePaneVisible) {
                                R.string.shell_side_pane_hide
                            } else {
                                R.string.shell_side_pane_show
                            },
                        ),
                        tint = if (useFrostedChrome) {
                            LocalContentColor.current
                        } else {
                            stargateColors?.labelColor
                                ?: cyberpunkColors?.labelColor
                                ?: artDecoStyle?.solidColor
                                ?: frostedCs.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }

    val artDecoDividerColor = artDecoStyle?.perimeterColor ?: artDecoStyle?.solidColor
    val verticalBorderColor = stargateColors?.divider ?: cyberpunkColors?.divider ?: artDecoDividerColor ?: Color.Unspecified
    val horizontalHingeDividerColor = stargateColors?.divider ?: cyberpunkColors?.divider ?: artDecoDividerColor ?: Color.Unspecified
    val hingeSpacerModifier = when {
        stargateColors != null -> Modifier.stargateTacticalFrame(
            borderColor = stargateColors.border,
            chevronColor = stargateColors.chevronActive,
            chamferSize = 4.dp,
            showChevronNotches = false,
            highContrast = effectiveHighContrast,
        )

        isCyberpunk -> Modifier.cyberpunkTacticalFrameForSurface(
            accentColor = cs.primary,
            containerColor = look.panelSurface,
            colorScheme = cs,
            cutSize = 4.dp,
            showTopEdgeTicks = false,
            highContrast = look.highContrast,
        )

        artDecoStyle != null -> Modifier.artDecoSteppedFrame(style = artDecoStyle)

        else -> Modifier
    }
    val tabletopHingeCenter: (@Composable BoxScope.() -> Unit)? =
        if (stargateColors != null) {
            {
                StargateChevronTelemetryAccent(
                    activeIndex = resolveNonWorldSplitHingeChevronIndex(effectiveDestination),
                    accentColor = cs.primary,
                    surfaceBackground = cs.background,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth(0.4f)
                        .height(4.dp)
                        .testTag("non_world_split_hinge_stargate_chevron_accent"),
                )
            }
        } else {
            null
        }

    FoldableTwoPaneScaffold(
        splitMode = splitMode,
        posture = posture,
        containerOriginInWindow = containerOriginInWindow,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        modifier = modifier.testTag("non_world_split_host"),
        showSecondary = sidePaneVisible,
        primaryWeight = splitSizing.primaryWeight,
        secondaryWeight = splitSizing.secondaryWeight,
        structuralPrimaryWeight = splitSizing.structuralPrimaryWeight,
        structuralSecondaryWeight = splitSizing.structuralSecondaryWeight,
        tabletopFallbackPrimaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
        tabletopFallbackSecondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
        bookFallbackPrimaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
        bookFallbackSecondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
        wideHorizontalSecondaryWidthDp = splitSizing.wideHorizontalSecondaryWidthDp,
        horizontalHingeDividerColor = horizontalHingeDividerColor,
        verticalHingeDividerColor = verticalBorderColor,
        verticalDividerColor = verticalBorderColor,
        hingeSpacerColor = resolveNonWorldSplitHingeSpacerColor(
            navChrome = pack.navChrome,
            highContrast = look.highContrast,
        ),
        hingeSpacerModifier = hingeSpacerModifier,
        tabletopHingeCenterContent = tabletopHingeCenter,
        trailingHorizontalRail =
        if ((useHeaderCollapse && sidePaneVisible) || isPortraitStackedMode) null else sidePaneToggleRail,
        trailingTabletopBar = if (useHeaderCollapse && sidePaneVisible) null else sidePaneToggleBar,
        primaryContent = { paneModifier ->
            Box(
                modifier = paneModifier
                    .onFocusChanged { primaryPaneHasFocus = it.hasFocus }
                    .testTag("non_world_split_primary_pane"),
            ) {
                wrappedPrimaryContent()
            }
        },
        secondaryContent = { paneModifier ->
            CompositionLocalProvider(
                LocalNonWorldSplitSelection provides selectionState,
                LocalInSplitCockpitPane provides true,
            ) {
                Box(
                    modifier = paneModifier
                        .onFocusChanged { secondaryPaneHasFocus = it.hasFocus }
                        .testTag("non_world_split_secondary_pane")
                        .safeAreaChromePadding(secondarySafeAreaEdges),
                ) {
                    if (isDualPaneInventoryActive) {
                        CompositionLocalProvider(
                            LocalInventoryHostContext provides InventoryHostContext(
                                canToggleDualPane = false,
                                isDualPaneActive = true,
                                onToggleDualPane = { host.inventoryPaneCoordinator.setDualPaneEnabled(false) },
                                canOpenNewWindow = true,
                                hasMultipleWindows = true,
                                onOpenNewWindow = { host.openNewInventoryWindow() },
                                onCloseAllWindows = { host.closeAllInventoryWindows() },
                                onCollapseSidePane = headerCollapseAction,
                                collapseIcon = headerCollapseIcon,
                            ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("inventory_dual_pane_secondary_host"),
                            ) {
                                InventoryScreen(
                                    host = host,
                                    instanceId = InventoryMultiPaneCoordinator.DUAL_PANE_SECONDARY_ID,
                                    showInlineTabs = true,
                                )
                            }
                        }
                    } else if (effectiveDestination.isDetailSplitDestination()) {
                        NonWorldDetailSidePane(
                            host = host,
                            destination = effectiveDestination,
                            paneMode = effectivePaneMode,
                            onCyclePaneMode = handleCyclePaneMode,
                            onSelectPaneMode = handleSelectPaneMode,
                            selectionState = selectionState,
                            compactChrome = useCompactSplitChrome,
                            hideSummaryChrome = isPortraitStackedImeActive,
                            onCollapseSidePane = headerCollapseAction,
                            collapseIcon = headerCollapseIcon,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        PersistentRadarMapPane(
                            host = host,
                            paneMode = effectivePaneMode,
                            onCyclePaneMode = handleCyclePaneMode,
                            onSelectPaneMode = handleSelectPaneMode,
                            destination = effectiveDestination,
                            selectionState = selectionState,
                            compactChrome = useCompactSplitChrome,
                            onCollapseSidePane = headerCollapseAction,
                            collapseIcon = headerCollapseIcon,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        },
    )
}

@Composable
internal fun SidePaneCollapseButton(
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = LinkpointIcons.Nav.ChevronRight,
) {
    ThemedIconButton(
        onClick = onCollapse,
        sound = UiInteractionSound.DRAWER_CLOSE,
        stateDescription = stringResource(R.string.a11y_state_expanded),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("non_world_side_pane_toggle"),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = stringResource(R.string.shell_side_pane_hide),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun resolveNonWorldDetailSelectionKey(
    destination: NavDestination,
    selectionState: NonWorldSplitSelectionState,
): Any? = when (destination) {
    NavDestination.CHAT -> selectionState.selectedChatThread
    NavDestination.INVENTORY -> selectionState.selectedInventoryItemId
    NavDestination.RADAR -> selectionState.selectedRadarAvatarId
    NavDestination.OUTFITS -> selectionState.selectedOutfitsKey
    NavDestination.OBJECTS -> selectionState.selectedObjectLocalId
    NavDestination.PARCEL -> selectionState.selectedParcelKey
    NavDestination.TRANSACTIONS -> selectionState.selectedTransactionId
    NavDestination.MUTE_LIST -> selectionState.selectedMuteEntry
    else -> null
}

internal fun destinationUsesNearbyDetailSummary(destination: NavDestination): Boolean = destination == NavDestination.CHAT ||
    destination == NavDestination.RADAR ||
    destination == NavDestination.MAP

@Composable
internal fun NonWorldDetailSummaryLine(
    destination: NavDestination,
    staticSummary: String,
    nearbyFlow: StateFlow<List<NearbyAvatar>>?,
    canShowNearbyFlow: StateFlow<Boolean>?,
    modifier: Modifier = Modifier,
    onComposed: (() -> Unit)? = null,
    nearbySummaryFormatter: @Composable (Int) -> String = { nearbyCount ->
        pluralStringResource(
            R.plurals.shell_non_world_nearby_count,
            nearbyCount,
            LocaleFormatters.formatInteger(nearbyCount),
        )
    },
    nearbyHiddenLabel: @Composable () -> String = {
        stringResource(R.string.social_rlva_flag_nearby_hidden)
    },
    content: @Composable (String) -> Unit = { summaryText ->
        Text(
            text = summaryText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.testTag("non_world_detail_summary"),
        )
    },
) {
    onComposed?.invoke()
    val summaryText = if (
        destinationUsesNearbyDetailSummary(destination) &&
        nearbyFlow != null &&
        canShowNearbyFlow != null
    ) {
        val canShowNearby by canShowNearbyFlow.collectAsStateWithLifecycle()
        if (canShowNearby) {
            val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
            val nearbyCount by remember(nearbyState) {
                derivedStateOf { nearbyState.value.size }
            }
            nearbySummaryFormatter(nearbyCount)
        } else {
            nearbyHiddenLabel()
        }
    } else {
        staticSummary
    }
    content(summaryText)
}

@Composable
internal fun PersistentRadarMapCensusLabel(
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    canShowNearbyFlow: StateFlow<Boolean>,
    agentPositionFlow: StateFlow<Vec3?>,
    modifier: Modifier = Modifier,
    onComposed: (() -> Unit)? = null,
    content: @Composable (canShowNearby: Boolean, nearbyCount: Int, inChatCount: Int) -> Unit =
        { canShowNearby, nearbyCount, inChatCount ->
            val censusLabel = if (canShowNearby) {
                pluralStringResource(
                    R.plurals.radar_avatar_census,
                    nearbyCount,
                    nearbyCount,
                    inChatCount,
                )
            } else {
                stringResource(R.string.social_rlva_flag_nearby_hidden)
            }
            Text(
                text = censusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier.testTag("persistent_pane_header_count"),
            )
        },
) {
    onComposed?.invoke()
    val canShowNearby by canShowNearbyFlow.collectAsStateWithLifecycle()
    if (!canShowNearby) {
        content(false, 0, 0)
        return
    }
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val censusCounts by remember(nearbyState, agentPosState) {
        derivedStateOf {
            val nearby = nearbyState.value
            val agentPos = agentPosState.value
            val refX = agentPos?.x ?: 128f
            val refY = agentPos?.y ?: 128f
            val inChatCount = nearby.count {
                RadarAccessibility.isInChatRange(
                    RadarFilterSortLogic.avatarDistanceMeters(it, refX, refY),
                )
            }
            nearby.size to inChatCount
        }
    }
    content(true, censusCounts.first, censusCounts.second)
}

/**
 * Contextual trailing detail pane for detail-capable destinations in the 56/44 split layout.
 */
@Composable
internal fun NonWorldDetailSidePane(
    host: ViewerHost,
    destination: NavDestination,
    modifier: Modifier = Modifier,
    paneMode: PersistentSidePaneMode =
        complementaryDefaultSidePaneModeFor(destination) ?: PersistentSidePaneMode.MAP,
    onCyclePaneMode: () -> Unit = {},
    onSelectPaneMode: (PersistentSidePaneMode) -> Unit = {},
    selectionState: NonWorldSplitSelectionState = remember { NonWorldSplitSelectionState() },
    isDetailHydrating: Boolean = selectionState.isDetailHydrating,
    compactChrome: Boolean = false,
    hideSummaryChrome: Boolean = false,
    onCollapseSidePane: (() -> Unit)? = null,
    collapseIcon: ImageVector = LinkpointIcons.Nav.ChevronRight,
) {
    val cs = MaterialTheme.colorScheme
    val snackbarHostState = LocalSnackbarHostState.current
    val coordinatorScope = rememberCoroutineScope()
    val actionCoordinator = rememberDetailInspectorActionCoordinator(
        snackbarHostState = snackbarHostState,
        scope = coordinatorScope,
    )
    val attachConflictCoordinator = rememberAttachmentConflictCoordinator(
        host = host,
        onStatus = { status ->
            actionCoordinator.showOutcome(
                message = status.text,
                isError = status.isError,
            )
        },
    )
    val region by host.session.region.collectAsStateWithLifecycle()
    val balance by host.session.balance.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val mutes by host.session.muteList.collectAsStateWithLifecycle()

    val activeSelectionKey: Any? = resolveNonWorldDetailSelectionKey(destination, selectionState)

    LaunchedEffect(destination) {
        actionCoordinator.onDestinationChanged()
        attachConflictCoordinator.dismissPendingAttachConflict()
        attachConflictCoordinator.dismissAttachPicker()
    }
    LaunchedEffect(activeSelectionKey) {
        actionCoordinator.onSelectionChanged(activeSelectionKey)
    }

    val (panelTitle, panelSubtitle, staticSummary) = when (destination) {
        NavDestination.CHAT -> Triple(
            stringResource(R.string.split_detail_chat_thread_context_title),
            region?.name ?: "—",
            "",
        )

        NavDestination.INVENTORY -> Triple(
            stringResource(R.string.tab_inventory),
            host.activeAccountLabel(),
            region?.name ?: "—",
        )

        NavDestination.RADAR -> Triple(
            stringResource(R.string.tab_radar),
            region?.name ?: "—",
            "",
        )

        NavDestination.MAP -> Triple(
            stringResource(R.string.tab_map),
            region?.name ?: "—",
            "",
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

    val outerPadding = if (compactChrome) 4.dp else 12.dp
    val bodySpacing = if (compactChrome) 8.dp else 12.dp
    val bodyPaddingOverride = if (compactChrome) PaddingValues(horizontal = 8.dp, vertical = 8.dp) else null
    val headerActions: (@Composable () -> Unit)? = onCollapseSidePane?.let { onCollapse ->
        {
            SidePaneCollapseButton(onCollapse = onCollapse, icon = collapseIcon)
        }
    }

    val overlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding()
    Box(
        modifier = modifier
            .padding(
                start = outerPadding,
                top = outerPadding,
                end = outerPadding,
                bottom = outerPadding + overlayBottom,
            )
            .testTag("non_world_detail_pane"),
    ) {
        CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
            val currentDestination = rememberUpdatedState(destination)
            val currentSelectionState = rememberUpdatedState(selectionState)
            val currentPaneMode = rememberUpdatedState(paneMode)
            val currentOnCyclePaneMode = rememberUpdatedState(onCyclePaneMode)
            val currentOnSelectPaneMode = rememberUpdatedState(onSelectPaneMode)
            val currentOnCollapseSidePane = rememberUpdatedState(onCollapseSidePane)
            val currentCollapseIcon = rememberUpdatedState(collapseIcon)
            val movablePersistentRadarMapPane = remember(host) {
                movableContentOf<Boolean> { useCompactChrome ->
                    val activeDest = currentDestination.value
                    val showOwnCollapse = useCompactChrome ||
                        activeDest == NavDestination.RADAR ||
                        activeDest == NavDestination.MAP
                    PersistentRadarMapPane(
                        host = host,
                        paneMode = currentPaneMode.value,
                        onCyclePaneMode = currentOnCyclePaneMode.value,
                        onSelectPaneMode = currentOnSelectPaneMode.value,
                        destination = activeDest,
                        selectionState = currentSelectionState.value,
                        compactChrome = useCompactChrome,
                        onCollapseSidePane = if (showOwnCollapse) currentOnCollapseSidePane.value else null,
                        collapseIcon = currentCollapseIcon.value,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            if (destination == NavDestination.RADAR || destination == NavDestination.MAP) {
                val detailTag = if (destination == NavDestination.RADAR) {
                    "detail_inspector_radar"
                } else {
                    "detail_inspector_map"
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(detailTag),
                ) {
                    movablePersistentRadarMapPane(compactChrome)
                }
            } else {
                ThemedToolPanel(
                    title = panelTitle,
                    subtitle = panelSubtitle,
                    accentColor = cs.primary,
                    headerActions = headerActions,
                    bodyPaddingOverride = bodyPaddingOverride,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(bodySpacing),
                    ) {
                        if (!hideSummaryChrome) {
                            val usesNearbySummary = destinationUsesNearbyDetailSummary(destination)
                            NonWorldDetailSummaryLine(
                                destination = destination,
                                staticSummary = staticSummary,
                                nearbyFlow = if (usesNearbySummary) host.visibleNearby else null,
                                canShowNearbyFlow = if (usesNearbySummary) host.canShowNearby else null,
                            )
                            if (
                                shouldShowNonWorldDetailSummaryDivider(
                                    cardStyle = LocalLinkpointLook.current.look.card,
                                    destination = destination,
                                    isDetailHydrating = isDetailHydrating,
                                )
                            ) {
                                ThemedHorizontalDivider(
                                    modifier = Modifier.testTag("non_world_detail_summary_divider"),
                                )
                            }
                        }
                        DetailInspectorStatusBannerHost(
                            coordinator = actionCoordinator,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        CompositionLocalProvider(LocalDetailInspectorActionCoordinator provides actionCoordinator) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                if (isDetailHydrating && destination != NavDestination.RADAR && destination != NavDestination.MAP) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .compactChromeAdaptiveVerticalScroll(),
                                    ) {
                                        SkeletonDetail(modifier = Modifier.fillMaxWidth())
                                    }
                                } else {
                                    when (destination) {
                                        NavDestination.CHAT -> ChatDetailInspector(
                                            host = host,
                                            selectionState = selectionState,
                                            actionCoordinator = actionCoordinator,
                                            modifier = Modifier.fillMaxSize(),
                                        )

                                        NavDestination.INVENTORY -> InventoryDetailInspector(
                                            host = host,
                                            selectionState = selectionState,
                                            actionCoordinator = actionCoordinator,
                                            attachConflictCoordinator = attachConflictCoordinator,
                                            modifier = Modifier.fillMaxSize(),
                                        )

                                        NavDestination.RADAR -> Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("detail_inspector_radar"),
                                        ) {
                                            movablePersistentRadarMapPane(compactChrome)
                                        }

                                        NavDestination.MAP -> Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("detail_inspector_map"),
                                        ) {
                                            movablePersistentRadarMapPane(compactChrome)
                                        }

                                        NavDestination.OUTFITS -> OutfitsDetailInspector(
                                            host = host,
                                            selectionState = selectionState,
                                            actionCoordinator = actionCoordinator,
                                            attachConflictCoordinator = attachConflictCoordinator,
                                            modifier = Modifier.fillMaxSize(),
                                        )

                                        NavDestination.OBJECTS -> ObjectsDetailInspector(
                                            host = host,
                                            selectionState = selectionState,
                                            actionCoordinator = actionCoordinator,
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
                                            actionCoordinator = actionCoordinator,
                                            modifier = Modifier.fillMaxSize(),
                                        )

                                        else -> movablePersistentRadarMapPane(compactChrome)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            DetailInspectorConfirmationDialogHost(coordinator = actionCoordinator)
            NonWorldDetailAttachmentConflictHost(
                host = host,
                coordinator = attachConflictCoordinator,
                onStatus = { status ->
                    actionCoordinator.showOutcome(
                        message = status.text,
                        isError = status.isError,
                    )
                },
            )
        }
    }
}

@Composable
private fun NonWorldDetailAttachmentConflictHost(
    host: ViewerHost,
    coordinator: AttachmentConflictCoordinator,
    onStatus: (OutfitStatusMessage) -> Unit,
) {
    if (coordinator.attachPickerItem == null && coordinator.pendingAttachConflict == null) return
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    LaunchedEffect(inventoryLocked, coordinator) {
        if (inventoryLocked) {
            coordinator.dismissPendingAttachConflict()
            coordinator.dismissAttachPicker()
        }
    }
    if (inventoryLocked) return
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val isOutfitMutationBusy = InventoryActionLogic.isOutfitMutationBusy(
        isSessionOutfitMutationBusy = isSessionOutfitMutationBusy,
        activeOutfitOperationFolderId = activeOutfitOperationFolderId,
    )
    AttachmentConflictCoordinatorHost(
        host = host,
        coordinator = coordinator,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        onStatus = onStatus,
    )
}

/**
 * Persistent Radar & Map side pane rendered on non-detail destinations (and directly on
 * [NavDestination.RADAR] and [NavDestination.MAP]) with a single header showing the active mode
 * title, live avatar and chat-range census, filtered mode switch controls, and collapse action.
 *
 * In [PersistentSidePaneMode.BOTH], renders the lightweight shared [RadarScope] and compact
 * [MapMiniReadout] without mounting full [RadarScreen] or [MapScreen].
 */
@Composable
internal fun PersistentRadarMapPane(
    host: ViewerHost,
    paneMode: PersistentSidePaneMode,
    onCyclePaneMode: () -> Unit,
    onSelectPaneMode: (PersistentSidePaneMode) -> Unit,
    modifier: Modifier = Modifier,
    destination: NavDestination? = null,
    selectionState: NonWorldSplitSelectionState = remember { NonWorldSplitSelectionState() },
    compactChrome: Boolean = false,
    onCollapseSidePane: (() -> Unit)? = null,
    collapseIcon: ImageVector = LinkpointIcons.Nav.ChevronRight,
) {
    val cs = MaterialTheme.colorScheme

    val allowedModes = remember(destination) {
        destination?.let(::allowedSidePaneModesFor)
            ?: listOf(
                PersistentSidePaneMode.BOTH,
                PersistentSidePaneMode.RADAR,
                PersistentSidePaneMode.MAP,
            )
    }
    val effectiveMode = if (paneMode in allowedModes) paneMode else allowedModes.first()

    val radarLabel = stringResource(R.string.tab_radar)
    val mapLabel = stringResource(R.string.tab_map)
    val locale = Locale.getDefault()
    val headerTitle = when (effectiveMode) {
        PersistentSidePaneMode.BOTH -> "${radarLabel.uppercase(locale)} · ${mapLabel.uppercase(locale)}"
        PersistentSidePaneMode.RADAR -> radarLabel.uppercase(locale)
        PersistentSidePaneMode.MAP -> mapLabel.uppercase(locale)
    }
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
    val lp = LocalLinkpoint.current
    val typography = MaterialTheme.typography
    val glassEnabled = LocalGlassEffectsEnabled.current
    val useFrostedHeader = resolveFrostedSplitChrome(
        pack = pack,
        glassEnabled = glassEnabled,
        highContrast = effectiveHighContrast,
    )
    val panelStyle = remember(pack, cs, typography, lp, look, glassEnabled) {
        panelChromeStyle(
            pack = pack,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = typography,
            extra = lp,
            resolvedLook = look,
            glassEnabled = glassEnabled,
        )
    }
    val stargateColors = if (pack.navChrome == NavChrome.STARGATE_COMMAND && !useFrostedHeader) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = cs.primary,
            surfaceBackground = look.panelSurface,
            highContrast = effectiveHighContrast,
        )
    } else {
        null
    }
    val bothChipLabel = "$radarLabel · $mapLabel"
    val paneBackground = if (pack.navChrome == NavChrome.PSP_XMB) {
        Color.Transparent
    } else {
        cs.surfaceContainerLow
    }
    val headerSurfaceModifier = when {
        useFrostedHeader -> Modifier.rememberThemedChromeSurfaceDecoration(
            pack = pack,
            accentColor = cs.primary,
            colorScheme = cs,
            glassAlpha = 0.82f,
            cornerRadius = 0.dp,
            bottomCornerRadius = 0.dp,
            drawRim = false,
            glassEnabled = true,
            cornerRadii = SurfaceCornerRadii.Zero,
        )

        stargateColors != null ->
            Modifier
                .background(look.panelSurface)
                .stargateTacticalFrame(
                    borderColor = stargateColors.border,
                    chevronColor = stargateColors.chevronActive,
                    chamferSize = 6.dp,
                    showChevronNotches = false,
                    highContrast = effectiveHighContrast,
                )

        else -> Modifier.background(cs.surfaceContainer)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(paneBackground)
            .testTag("persistent_radar_map_pane"),
    ) {
        val wideHeader = (
            maxWidth.value > PERSISTENT_WIDE_HEADER_MIN_WIDTH_DP ||
                (
                    maxWidth.value >= PERSISTENT_BOTH_HORIZONTAL_MIN_WIDTH_DP &&
                        maxHeight.value < PERSISTENT_BOTH_VERTICAL_SCROLL_THRESHOLD_DP
                    )
            ) && currentEffectiveFontScale() < COMPACT_FONT_SCALE_BREAKPOINT
        val headerTitleBlock: @Composable (Modifier) -> Unit = { titleModifier ->
            val headerCs = MaterialTheme.colorScheme
            Column(
                modifier = titleModifier,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing / 2),
            ) {
                if (stargateColors != null) {
                    StargateChevronTelemetryAccent(
                        activeIndex = resolvePersistentRadarMapChevronIndex(effectiveMode),
                        chevronCount = 3,
                        accentColor = headerCs.primary,
                        surfaceBackground = look.panelSurface,
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .testTag("persistent_radar_map_stargate_chevron_accent")
                            .clearAndSetSemantics {},
                    )
                }
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = stargateColors?.labelColor ?: headerCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("persistent_pane_header_title"),
                )
                PersistentRadarMapCensusLabel(
                    nearbyFlow = host.visibleNearby,
                    canShowNearbyFlow = host.canShowNearby,
                    agentPositionFlow = host.session.agentPosition,
                )
            }
        }
        val modeChipsRow: @Composable (Modifier) -> Unit = { chipsModifier ->
            val density = LocalLinkpointDensity.current
            FlowRow(
                modifier = chipsModifier,
                horizontalArrangement = Arrangement.spacedBy(
                    if (compactChrome) density.compactSpacing else density.listSpacing,
                ),
                verticalArrangement = Arrangement.spacedBy(
                    if (compactChrome) density.microSpacing else density.compactSpacing,
                ),
            ) {
                if (PersistentSidePaneMode.BOTH in allowedModes) {
                    ThemedChip(
                        selected = effectiveMode == PersistentSidePaneMode.BOTH,
                        onClick = { onSelectPaneMode(PersistentSidePaneMode.BOTH) },
                        label = {
                            Text(
                                text = bothChipLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("persistent_pane_mode_chip"),
                    )
                }
                if (PersistentSidePaneMode.RADAR in allowedModes) {
                    ThemedChip(
                        selected = effectiveMode == PersistentSidePaneMode.RADAR,
                        onClick = { onSelectPaneMode(PersistentSidePaneMode.RADAR) },
                        label = { Text(radarLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("persistent_pane_mode_radar"),
                    )
                }
                if (PersistentSidePaneMode.MAP in allowedModes) {
                    ThemedChip(
                        selected = effectiveMode == PersistentSidePaneMode.MAP,
                        onClick = { onSelectPaneMode(PersistentSidePaneMode.MAP) },
                        label = { Text(mapLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("persistent_pane_mode_map"),
                    )
                }
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            FrostedBackdropScope(
                active = useFrostedHeader,
                containerTint = cs.surfaceContainerHigh,
                rawContentColor = look.liquidGlassForeground,
                glassAlpha = 0.82f,
                refractionStrength = 0.95f,
            ) {
                if (wideHeader) {
                    val density = LocalLinkpointDensity.current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(headerSurfaceModifier)
                            .padding(
                                horizontal = if (compactChrome) density.textButtonHorizontalPadding else density.listSpacing,
                                vertical = if (compactChrome) density.microSpacing else density.compactSpacing,
                            )
                            .testTag("persistent_radar_map_header"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(
                            if (compactChrome) density.compactSpacing else density.listSpacing,
                        ),
                    ) {
                        headerTitleBlock(Modifier.weight(1f))
                        if (allowedModes.size > 1) {
                            modeChipsRow(Modifier)
                        }
                        if (onCollapseSidePane != null) {
                            SidePaneCollapseButton(onCollapse = onCollapseSidePane, icon = collapseIcon)
                        }
                    }
                } else {
                    val density = LocalLinkpointDensity.current
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(headerSurfaceModifier)
                            .padding(
                                horizontal = if (compactChrome) density.textButtonHorizontalPadding else density.listSpacing,
                                vertical = if (compactChrome) density.microSpacing else density.compactSpacing,
                            )
                            .testTag("persistent_radar_map_header"),
                        verticalArrangement = Arrangement.spacedBy(
                            if (compactChrome) density.microSpacing else density.compactSpacing,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(
                                if (compactChrome) density.compactSpacing else density.listSpacing,
                            ),
                        ) {
                            headerTitleBlock(Modifier.weight(1f))
                            if (onCollapseSidePane != null) {
                                SidePaneCollapseButton(onCollapse = onCollapseSidePane, icon = collapseIcon)
                            }
                        }
                        if (allowedModes.size > 1) {
                            modeChipsRow(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            PanelDividerRule(panelStyle)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .shellOverlayBottomPadding(),
            ) {
                CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                    when (effectiveMode) {
                        PersistentSidePaneMode.BOTH -> {
                            BoxWithConstraints(
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                val contentPadding = if (compactChrome) 6.dp else 8.dp
                                val bothScrollState = rememberScrollState()
                                val useScrollableBoth = maxHeight.value < PERSISTENT_BOTH_VERTICAL_SCROLL_THRESHOLD_DP
                                val stackHorizontally = shouldStackPersistentBothHorizontally(
                                    availableWidthDp = maxWidth.value,
                                    availableHeightDp = maxHeight.value,
                                )
                                MovableTwoPaneContainer(
                                    useTwoPane = stackHorizontally,
                                    layoutKey = Pair(stackHorizontally, useScrollableBoth),
                                    twoPaneModifier = Modifier.fillMaxSize(),
                                    stackedModifier = Modifier
                                        .fillMaxSize()
                                        .then(
                                            if (useScrollableBoth) {
                                                Modifier.verticalScroll(bothScrollState)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(contentPadding),
                                    primaryTwoPaneModifier = {
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .testTag("persistent_pane_radar_section")
                                            .padding(contentPadding)
                                    },
                                    secondaryTwoPaneModifier = {
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .testTag("persistent_pane_map_section")
                                            .then(
                                                if (useScrollableBoth) {
                                                    Modifier.verticalScroll(bothScrollState)
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .padding(contentPadding)
                                    },
                                    primaryStackedModifier = {
                                        if (useScrollableBoth) {
                                            Modifier
                                                .fillMaxWidth()
                                                .height(PERSISTENT_BOTH_VERTICAL_RADAR_MIN_HEIGHT_DP.dp)
                                                .testTag("persistent_pane_radar_section")
                                        } else {
                                            Modifier
                                                .weight(1f)
                                                .fillMaxWidth()
                                                .testTag("persistent_pane_radar_section")
                                        }
                                    },
                                    secondaryStackedModifier = {
                                        Modifier
                                            .fillMaxWidth()
                                            .testTag("persistent_pane_map_section")
                                    },
                                    verticalArrangement = Arrangement.spacedBy(contentPadding),
                                    divider = { ThemedVerticalDivider() },
                                    primaryContent = { paneMod ->
                                        Box(modifier = paneMod) {
                                            RadarScope(
                                                host = host,
                                                selectedAvatarId = selectionState.selectedRadarAvatarId,
                                                onSelectAvatar = { avatarId -> selectionState.selectRadarAvatar(avatarId) },
                                                modifier = Modifier.fillMaxSize(),
                                                compact = stackHorizontally,
                                            )
                                        }
                                    },
                                    secondaryContent = { paneMod ->
                                        Box(
                                            modifier = paneMod,
                                            contentAlignment = Alignment.TopCenter,
                                        ) {
                                            MapMiniReadout(
                                                host = host,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    },
                                )
                            }
                        }

                        PersistentSidePaneMode.RADAR -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("persistent_pane_radar_section"),
                            ) {
                                RadarScreen(host = host)
                            }
                        }

                        PersistentSidePaneMode.MAP -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("persistent_pane_map_section"),
                            ) {
                                MapScreen(host = host)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun createNonWorldInventoryHostContext(
    host: ViewerHost,
    canToggleDualPaneInventory: Boolean,
    isDualPaneInventoryActive: Boolean,
    sidePaneVisible: Boolean,
    onToggleSidePaneVisible: () -> Unit,
): InventoryHostContext = InventoryHostContext(
    canToggleDualPane = canToggleDualPaneInventory,
    isDualPaneActive = isDualPaneInventoryActive,
    onToggleDualPane = if (canToggleDualPaneInventory) {
        {
            if (isDualPaneInventoryActive) {
                host.inventoryPaneCoordinator.setDualPaneEnabled(false)
            } else {
                host.inventoryPaneCoordinator.setDualPaneEnabled(true)
                if (!sidePaneVisible) {
                    onToggleSidePaneVisible()
                }
            }
        }
    } else {
        null
    },
    canOpenNewWindow = true,
    hasMultipleWindows = isDualPaneInventoryActive,
    onOpenNewWindow = { host.openNewInventoryWindow() },
    onCloseAllWindows = { host.closeAllInventoryWindows() },
)
