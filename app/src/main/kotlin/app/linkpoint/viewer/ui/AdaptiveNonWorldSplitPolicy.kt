package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.ArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.ChromeSurfaceDecorationKind
import app.linkpoint.viewer.ui.components.PipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.pipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceDecorationKind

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

internal fun resolveNonWorldSplitPipBoyColors(
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    accentColor: Color = colorScheme.primary,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
    highContrast: Boolean = false,
): PipBoyTelemetryColors? = if (navChrome == NavChrome.PIP_BOY) {
    pipBoyTelemetryColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        highContrast = highContrast,
    )
} else {
    null
}

internal fun resolveNonWorldSplitPipBoyHingeTelemetryIndex(
    destination: NavDestination,
    segmentCount: Int = 8,
): Int {
    require(segmentCount > 0) { "segmentCount must be positive, was $segmentCount" }
    return ((destination.ordinal % segmentCount) + segmentCount) % segmentCount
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

internal fun resolveNonWorldSecondarySafeAreaEdges(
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
