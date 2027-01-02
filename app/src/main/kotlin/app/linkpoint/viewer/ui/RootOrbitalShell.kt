package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.themedBorder
import kotlin.math.abs

/**
 * Computes a WCAG 2.2 contrast-compliant subtitle foreground color (`>= 4.5:1` AA, or `>= 7.0:1`
 * when [highContrast] is true) for the Orbital HUD canopy bar against its `surfaceContainerHigh`
 * backdrop (and against the plain + damped AGSL frosted composite envelope over `#000000` and
 * `#FFFFFF` scenes when [glassEnabled] is true) across all canonical palettes.
 */
internal fun resolveOrbitalCanopySubtitleColor(
    colorScheme: ColorScheme,
    glassEnabled: Boolean = false,
    highlight: Color? = null,
    isLight: Boolean = ColorContrast.relativeLuminance(colorScheme.surfaceContainerHigh) >= 0.35,
    glassAlpha: Float = 0.82f,
    refractionStrength: Float = 0.95f,
    highContrast: Boolean = false,
): Color {
    val minRatio = ColorContrast.textFloor(highContrast)
    if (!glassEnabled) {
        return ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = colorScheme.surfaceContainerHigh,
            minRatio = minRatio,
        )
    }
    val resolvedHighlight = highlight ?: ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val frostedTint = ColorContrast.resolveLiquidGlassTintForContrast(
        baseTint = colorScheme.surfaceContainerHigh,
        alpha = glassAlpha,
        highlight = resolvedHighlight,
        isLight = isLight,
        highContrast = highContrast,
        refractionStrength = refractionStrength,
    )
    val backgrounds = listOf(colorScheme.surfaceContainerHigh.copy(alpha = 1f)) +
        ColorContrast.liquidGlassCompositeEnvelope(
            tint = frostedTint,
            highlight = resolvedHighlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
        )
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = backgrounds,
        minRatio = minRatio,
    )
}

/**
 * Resolves the Orbital HUD outer shell chrome (canopy, dock capsule, wide rail) and beacon dot
 * accent border color so [ColorScheme.primary] meets [ColorContrast.chromeFloor] (`3.0:1` AA, or
 * `4.5:1` when [highContrast] is true) against opaque [ColorScheme.surfaceContainerHigh],
 * [ColorScheme.surfaceContainer], and [ColorScheme.background] as well as the frosted
 * composite envelopes over `#000000` and `#FFFFFF` scenes.
 */
internal fun resolveOrbitalCapsuleBorderColor(
    colorScheme: ColorScheme,
    highContrast: Boolean = false,
): Color = app.linkpoint.viewer.theme.resolveOrbitalCapsuleBorderColor(
    colorScheme = colorScheme,
    highContrast = highContrast,
)

/**
 * Resolves the Orbital HUD active navigation pill border color by clamping
 * [resolveOrbitalCapsuleBorderColor] against the opaque [ContainerTone.PRIMARY] pill fill via
 * [ResolvedLook.resolveInteractiveBorderColor], ensuring >= 3.0:1 non-text contrast (4.5:1 in
 * high-contrast mode) across all canonical palettes in both frosted and opaque modes.
 */
internal fun resolveOrbitalActiveNavPillBorderColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
): Color = look.resolveInteractiveBorderColor(
    color = resolveOrbitalCapsuleBorderColor(colorScheme, highContrast = look.highContrast),
    containerColor = colorScheme.opaqueContainerColors(ContainerTone.PRIMARY).container,
)

/**
 * Resolves a WCAG 2.2 non-text contrast-compliant (`look.chromeFloor`: `>= 3.0:1` AA, or
 * `>= 4.5:1` in System High Contrast) divider color for [OrbitalHudShell]'s wide start rail.
 *
 * Inside the rail (`onBackground = false`), returns [ResolvedLook.liquidGlassRimBorder] when
 * frosted glass is enabled and clamps [ColorScheme.outlineVariant] against opaque
 * [ColorScheme.surfaceContainerHigh] (and [ColorScheme.surfaceContainer]) when glass is disabled.
 * For dividers drawn over [ColorScheme.background] (`onBackground = true`), clamps the resolved
 * divider color against opaque [ColorScheme.background] so dividers pass [ResolvedLook.chromeFloor]
 * on all palettes.
 */
internal fun resolveOrbitalRailDividerColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    glassEnabled: Boolean,
    onBackground: Boolean = false,
): Color {
    val railDivider = if (glassEnabled) {
        look.liquidGlassRimBorder
    } else {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.outlineVariant,
            backgrounds = listOf(
                colorScheme.surfaceContainerHigh.copy(alpha = 1f),
                colorScheme.surfaceContainer.copy(alpha = 1f),
            ),
            minRatio = look.chromeFloor,
        )
    }
    return if (onBackground) {
        ColorContrast.ensureMinContrast(
            fg = railDivider,
            bg = colorScheme.background.copy(alpha = 1f),
            minRatio = look.chromeFloor,
        )
    } else {
        railDivider
    }
}

private val ORBITAL_RAIL_BEACON_HEIGHT = 10.dp

/**
 * Fixed vertical chrome budget passed from [OrbitalHudShell] to [DecoratedScrollableShellRail]
 * so [computeFitRailMetrics] accounts for the 10dp beacon dot and, when compact landscape mode
 * merges the top header into the rail, the 48dp [ShellCompactRailHeaderSection], horizontal
 * divider, and two extra `Column` gaps.
 */
@Immutable
internal data class OrbitalRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveOrbitalRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): OrbitalRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        val mergedHeaderHeight = compactHeaderHeight + ORBITAL_RAIL_BEACON_HEIGHT
        OrbitalRailChromeBudget(
            baseHeaderHeight = mergedHeaderHeight,
            minHeaderHeight = mergedHeaderHeight,
            extraFixedHeight = safeDivider + safeGap * 2,
        )
    } else {
        OrbitalRailChromeBudget(
            baseHeaderHeight = ORBITAL_RAIL_BEACON_HEIGHT,
            minHeaderHeight = ORBITAL_RAIL_BEACON_HEIGHT,
            extraFixedHeight = 0.dp,
        )
    }
}

@Composable
private fun rememberOrbitalRailChromeBudget(
    state: ShellChromeState,
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): OrbitalRailChromeBudget {
    val activeSafetyPillCount = if (mergeHeaderIntoRail) {
        rememberActiveCompactRailSafetyPillCount(state)
    } else {
        0
    }
    val safetyPillSpacing = LocalLinkpointDensity.current.microSpacing.coerceAtMost(
        SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
    )
    return resolveOrbitalRailChromeBudget(
        baseGap = baseGap,
        mergeHeaderIntoRail = mergeHeaderIntoRail,
        dividerThickness = dividerThickness,
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
    )
}

private const val POST_RAIL_GEOMETRY_WIDTH_TOLERANCE_DP = 0.5f

/**
 * Single root-published split state derived from the active [LinkpointWindowClass] and measured
 * post-rail [containerWidthDp], feeding shell chrome, shortcuts, and mounted split hosts uniformly.
 */
internal data class RootPostRailSplitState(
    val windowClass: LinkpointWindowClass,
    val containerWidthDp: Float,
    val worldSplitMode: SplitCockpitMode,
    val nonWorldSplitMode: SplitCockpitMode,
)

/**
 * Returns whether [measured] and [current] share the same horizontal shell geometry (width,
 * orientation, and foldable posture) so a previously measured post-rail width remains valid
 * across font-scale, Large Type, Desktop Floaters, or vertical IME height changes.
 */
internal fun hasMatchingPostRailGeometry(
    measured: LinkpointWindowClass,
    current: LinkpointWindowClass,
): Boolean = abs(measured.widthDp - current.widthDp) <= POST_RAIL_GEOMETRY_WIDTH_TOLERANCE_DP &&
    measured.orientation == current.orientation &&
    measured.posture == current.posture

/**
 * Resolves the effective post-rail width for [windowClass], reusing
 * [activePostRailSplitState]'s measured width when its structural geometry matches and falling
 * back to [windowClass.widthDp] when width, orientation, or foldable posture has changed.
 */
internal fun resolveEffectiveShellPostRailWidthDp(
    windowClass: LinkpointWindowClass,
    activePostRailSplitState: RootPostRailSplitState,
): Float = if (hasMatchingPostRailGeometry(activePostRailSplitState.windowClass, windowClass)) {
    activePostRailSplitState.containerWidthDp
} else {
    windowClass.widthDp
}

/**
 * Resolves the outer shell's [RootPostRailSplitState] from the canonical [windowClass] and the
 * latest body-measured [activePostRailSplitState].
 */
internal fun resolveShellRootPostRailSplitState(
    windowClass: LinkpointWindowClass,
    activePostRailSplitState: RootPostRailSplitState,
    desktopFloatersEnabled: Boolean = false,
): RootPostRailSplitState = resolveRootPostRailSplitState(
    windowClass = windowClass,
    containerWidthDp = resolveEffectiveShellPostRailWidthDp(
        windowClass = windowClass,
        activePostRailSplitState = activePostRailSplitState,
    ),
    desktopFloatersEnabled = desktopFloatersEnabled,
)

internal fun resolveRootPostRailSplitState(
    windowClass: LinkpointWindowClass,
    containerWidthDp: Float,
    desktopFloatersEnabled: Boolean = false,
): RootPostRailSplitState {
    val safeContainerWidthDp = if (containerWidthDp.isFinite() && containerWidthDp > 0f) {
        containerWidthDp
    } else {
        windowClass.widthDp
    }
    return RootPostRailSplitState(
        windowClass = windowClass,
        containerWidthDp = safeContainerWidthDp,
        worldSplitMode = resolveSplitCockpitMode(
            windowClass = windowClass,
            desktopFloatersEnabled = desktopFloatersEnabled,
            containerWidthDp = safeContainerWidthDp,
        ),
        nonWorldSplitMode = resolveNonWorldSplitMode(
            windowClass = windowClass,
            containerWidthDp = safeContainerWidthDp,
        ),
    )
}

internal fun resolveOrbitalWideCanopyMaxWidth(
    splitMode: SplitCockpitMode,
    viewportWidthDp: Dp?,
    startInset: Dp,
    horizontalPadding: Dp,
    isSplitCockpitOpen: Boolean = true,
    bookLeadingPaneWidthDp: Dp? = null,
): Dp {
    val safeStartInset = if (startInset.value.isFinite()) startInset.coerceAtLeast(0.dp) else 0.dp
    val safeHorizontalPadding = if (horizontalPadding.value.isFinite()) horizontalPadding.coerceAtLeast(0.dp) else 0.dp
    if (bookLeadingPaneWidthDp != null) {
        val safeBookWidth = if (bookLeadingPaneWidthDp.value.isFinite()) bookLeadingPaneWidthDp.coerceAtLeast(0.dp) else 0.dp
        val availableWidth = (safeBookWidth - safeStartInset - safeHorizontalPadding).coerceAtLeast(0.dp)
        return minOf(ORBITAL_WIDE_CANOPY_MAX_WIDTH, availableWidth)
    }
    if (!isSplitCockpitOpen || viewportWidthDp == null || !viewportWidthDp.value.isFinite() || viewportWidthDp <= 0.dp) {
        return ORBITAL_WIDE_CANOPY_MAX_WIDTH
    }
    val primaryPaneWidth = when (splitMode) {
        SplitCockpitMode.BOOK -> viewportWidthDp * 0.5f

        SplitCockpitMode.WIDE_HORIZONTAL -> resolveWideHorizontalSplitGeometry(
            containerWidthDp = viewportWidthDp.value,
            floatingStartInsetDp = safeStartInset.value,
        ).primaryWidthDp.dp

        SplitCockpitMode.NONE,
        SplitCockpitMode.TABLETOP,
        SplitCockpitMode.PORTRAIT_STACKED,
        SplitCockpitMode.DESKTOP_FLOATERS,
        -> return ORBITAL_WIDE_CANOPY_MAX_WIDTH
    }
    val availableWidth = (primaryPaneWidth - safeStartInset - safeHorizontalPadding).coerceAtLeast(0.dp)
    return minOf(ORBITAL_WIDE_CANOPY_MAX_WIDTH, availableWidth)
}

/** 7. Orbital HUD: floating translucent spatial canopy + glowing capsule pill dock. */
@Composable
internal fun OrbitalHudShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = state.look
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val capsuleShape = look.navIndicatorShape
    val canopyShape = RoundedCornerShape(state.layout.cornerLarge)
    val tabShape = RoundedCornerShape(state.layout.cornerSmall)
    val railShape = RoundedCornerShape(state.layout.cornerLarge)
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val accentBorderColor = resolveOrbitalCapsuleBorderColor(cs, highContrast = look.highContrast)
    val activePillContainerColor = cs.opaqueContainerColors(ContainerTone.PRIMARY).container
    val capsuleBorder = look.borderStroke(accentBorderColor, width = chromeRuleWidth)
    val canopyTitleColor = if (glassEnabled) look.liquidGlassForeground else cs.onSurface
    val inactiveTabColor = if (glassEnabled) look.liquidGlassSecondaryForeground else cs.onSurfaceVariant
    val inactivePillBorderColor = if (glassEnabled) look.liquidGlassRimBorder else cs.outlineVariant
    val chromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val floatOverWorld = state.selectedDestination == NavDestination.WORLD
    val imeVisible = rememberEffectiveImeVisible()
    val density = LocalDensity.current
    val windowWidthDp = currentLinkpointWindowClass().widthDp.dp
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val effectiveNavChrome = resolveEffectiveNavChrome(
        requested = NavChrome.ORBITAL_HUD,
        keypadActive = keypadActive,
    )
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(state.viewportWidthDp)
    val effectiveCompactPolicy = resolveEffectiveShellCompactHeightPolicy(
        effectiveNavChrome = effectiveNavChrome,
        keypadActive = keypadActive,
        hasBookLeadingPane = bookLeadingPaneWidthDp != null,
        isCompactHeight = state.isCompactHeight,
        compactPolicy = compactPolicy,
    )
    val useBookCompactRail = effectiveCompactPolicy.useStartRail && !compactPolicy.useStartRail
    val useStartRail = effectiveCompactPolicy.useStartRail
    val renderedNavChromeMode = if (useStartRail) {
        RenderedNavChromeMode.START_RAIL
    } else {
        RenderedNavChromeMode.COMPACT_BAR
    }
    val bookDockWidthDp = if (!useStartRail) bookLeadingPaneWidthDp else null
    val dockAvailableWidthDp = rememberFloatingDockAvailableWidthDp(
        outerHorizontalMarginDp = panelGap,
        bookDockWidthDp = bookDockWidthDp,
        viewportWidthDp = state.viewportWidthDp,
    )
    val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
        windowWidthDp = dockAvailableWidthDp,
        fontScale = currentEffectiveFontScale(),
    )
    val adaptiveRailWidth = rememberAdaptiveRailWidth(rememberOrbitalRailBaseWidth(state, floatOverWorld))
    val canopyVerticalMargin = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else (panelGap * 0.6f).coerceAtLeast(4.dp)
    val errorBannerActive = rememberErrorRecoveryBannerActive(state.host)
    val mergedBannerActive = floatOverWorld && compactPolicy.mergeHeaderIntoRail && errorBannerActive
    var canopyHeightPx by remember { mutableIntStateOf(0) }
    var canopyWidthPx by remember { mutableIntStateOf(0) }
    var mergedBannerHeightPx by remember(mergedBannerActive) { mutableIntStateOf(0) }
    var dockHeightPx by remember { mutableIntStateOf(0) }
    var startRailWidthPx by remember { mutableIntStateOf(0) }

    val topOverlayInsetDp = when {
        !floatOverWorld -> 0.dp
        compactPolicy.mergeHeaderIntoRail -> if (mergedBannerActive) with(density) { mergedBannerHeightPx.toDp() } else 0.dp
        canopyHeightPx > 0 -> with(density) { canopyHeightPx.toDp() }
        else -> packGeometry.toolbarHeightDp.dp + canopyVerticalMargin * 2
    }
    val bottomInset = if (floatOverWorld && !useStartRail && !imeVisible) {
        if (dockHeightPx > 0) {
            with(density) { dockHeightPx.toDp() }
        } else {
            dockBarHeight + canopyVerticalMargin * 2
        }
    } else {
        0.dp
    }
    val startInset = if (floatOverWorld && useStartRail) {
        if (startRailWidthPx > 0) {
            with(density) { startRailWidthPx.toDp() }
        } else {
            adaptiveRailWidth + panelGap
        }
    } else {
        0.dp
    }
    val isHorizontalSplit = state.isSplitCockpitOpen &&
        (state.splitMode == SplitCockpitMode.BOOK || state.splitMode == SplitCockpitMode.WIDE_HORIZONTAL)
    val useTopLeadingCanopyClearance = floatOverWorld &&
        useStartRail &&
        !compactPolicy.mergeHeaderIntoRail &&
        !isHorizontalSplit &&
        bookLeadingPaneWidthDp == null &&
        !errorBannerActive
    val topLeadingClearance = if (useTopLeadingCanopyClearance && topOverlayInsetDp > 0.dp) {
        val measuredCanopySpanWidthDp = if (canopyWidthPx > 0) {
            with(density) { canopyWidthPx.toDp() }
        } else {
            ORBITAL_WIDE_CANOPY_MAX_WIDTH + panelGap * 2
        }
        ShellTopLeadingClearance(
            heightDp = topOverlayInsetDp,
            occupiedWidthDp = startInset + measuredCanopySpanWidthDp,
            contentStartOffsetDp = startInset,
            includesTopSafeArea = true,
        )
    } else {
        ShellTopLeadingClearance.Zero
    }
    val floatingTopInset = if (useTopLeadingCanopyClearance) 0.dp else topOverlayInsetDp

    val topInsetReporter = LocalShellTopOverlayInsetReporter.current
    val topLeadingClearanceReporter = LocalShellTopLeadingClearanceReporter.current
    val reportedFullWidthTopInsetDp = if (topLeadingClearanceReporter != null) {
        floatingTopInset
    } else {
        topOverlayInsetDp
    }
    DisposableEffect(topInsetReporter, reportedFullWidthTopInsetDp) {
        topInsetReporter?.invoke(reportedFullWidthTopInsetDp)
        onDispose {
            topInsetReporter?.invoke(0.dp)
        }
    }
    DisposableEffect(topLeadingClearanceReporter, topLeadingClearance) {
        topLeadingClearanceReporter?.invoke(topLeadingClearance)
        onDispose {
            topLeadingClearanceReporter?.invoke(ShellTopLeadingClearance.Zero)
        }
    }

    val railBaseGap = panelGap.coerceIn(4.dp, 10.dp)
    val railBudget = rememberOrbitalRailChromeBudget(state, railBaseGap, compactPolicy.mergeHeaderIntoRail, chromeRuleWidth)
    val orbitalRail: @Composable (Modifier) -> Unit = { railModifier ->
        Box(
            modifier = railModifier
                .safeStartRailPadding()
                .padding(start = panelGap, top = panelGap, bottom = panelGap),
        ) {
            val effectiveFontScale = currentEffectiveFontScale()
            val railLabelLineHeight = currentRailLabelLineHeight()
            DecoratedScrollableShellRail(
                color = cs.surfaceContainerHigh,
                baseWidth = rememberOrbitalRailBaseWidth(state, floatOverWorld),
                shape = railShape,
                cornerRadius = state.layout.cornerLarge,
                border = capsuleBorder,
                tonalElevation = chromeElevation,
                shadowElevation = chromeElevation,
                applySystemBarPadding = false,
                applySurfaceTreatment = true,
                modifier = Modifier.testTag("shell_orbital_rail"),
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.microSpacing,
                    vertical = LocalLinkpointDensity.current.listSpacing,
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 68.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = effectiveFontScale,
                    labelLineHeight = railLabelLineHeight,
                ),
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                labelLineHeight = railLabelLineHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                fillMaxHeight = !floatOverWorld,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = resolveOrbitalRailDividerColor(
                            colorScheme = cs,
                            look = look,
                            glassEnabled = glassEnabled,
                        ),
                    )
                }
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(look.badgeShape)
                        .background(accentBorderColor),
                )
                for (dest in state.navLayout.wideItems) {
                    val active = state.isWideDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp)
                        .railItemModifier(selected = active, destination = dest)
                        .clip(tabShape)
                        .orbitalNavPillBorder(
                            active = active,
                            chromeRuleWidth = chromeRuleWidth,
                            activeColor = accentBorderColor,
                            activeContainerColor = activePillContainerColor,
                            inactiveColor = inactivePillBorderColor,
                            shape = tabShape,
                        ).background(
                            if (active) activePillContainerColor else Color.Transparent,
                        ).shellTabSelectable(
                            selected = active,
                            shape = tabShape,
                            onClick = { state.onSelectDestination(dest) },
                        ).shellChatDropTarget(state, dest, tabShape)
                        .padding(
                            vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing,
                            horizontal = if (isCompressed) 1.dp else 2.dp,
                        )
                        .testTag("nav_tab_${dest.testTagKey}")
                    Column(
                        modifier = itemModifier,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ShellBadgedTabIcon(
                            destination = dest,
                            badgeCount = badgeCount,
                            tint = if (active) cs.onPrimaryContainer else inactiveTabColor,
                            iconSize = 18.dp,
                            active = active,
                        )
                        if (!isCompressed) {
                            Spacer(Modifier.height(2.dp))
                        }
                        Text(
                            text = localizedTabLabel(
                                dest,
                                ShellTabLabelCasing.UPPERCASE,
                                useRailLabel = !isCompressed || hasAbbreviatedRailLabel(dest),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) cs.onPrimaryContainer else inactiveTabColor,
                            maxLines = if (isCompressed) 1 else 2,
                            softWrap = true,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    val orbitalCanopy: @Composable (Modifier, Dp, Dp?) -> Unit =
        { canopyModifier, reservedLeadingWidthDp, availableWidthDpOverride ->
            val collapseHeader = rememberShouldCollapseShellHeader(effectiveCompactPolicy, state)
            ShellTopBarFrame(
                host = state.host,
                modifier = canopyModifier,
                applyStatusBarsPadding = false,
                applySurfaceTreatment = true,
                bannerOutsideSurface = true,
                containerColor = cs.surfaceContainerHigh,
                shape = canopyShape,
                cornerRadius = state.layout.cornerLarge,
                border = capsuleBorder,
                tonalElevation = chromeElevation,
                shadowElevation = chromeElevation,
                clampToBookLeadingPane = false,
                availableWidthDpOverride = availableWidthDpOverride,
                containerModifier = Modifier.testTag("shell_orbital_canopy"),
            ) {
                ShellHeaderRow(
                    state = state,
                    modifier = Modifier.padding(
                        start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                        end = LocalLinkpointDensity.current.compactSpacing,
                        top = if (collapseHeader) 0.dp else 2.dp,
                        bottom = if (collapseHeader) 0.dp else 2.dp,
                    ),
                    titleText = if (state.layout.uppercaseHeaders) state.title.uppercase() else state.title,
                    subtitleText = if (floatOverWorld && useStartRail) "" else state.subtitle.uppercase(),
                    titleStyle = MaterialTheme.typography.titleSmall,
                    titleColor = canopyTitleColor,
                    titleLetterSpacing = state.layout.headerLetterSpacing.sp,
                    subtitleColor = resolveOrbitalCanopySubtitleColor(
                        colorScheme = cs,
                        glassEnabled = glassEnabled,
                        highlight = lp.specularHighlight,
                        isLight = lp.isLight,
                        highContrast = look.highContrast,
                    ),
                    leadingContent = {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(look.badgeShape)
                                .background(accentBorderColor),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    },
                    trailingActions = {
                        HeaderActionIcons(
                            state = state,
                            forceCollapseSecondary = (floatOverWorld && useStartRail) || useBookCompactRail,
                            reservedLeadingWidthDp = reservedLeadingWidthDp.coerceAtLeast(0.dp),
                        )
                    },
                    collapseToSingleLine = collapseHeader,
                )
            }
        }

    val orbitalDock: @Composable (Modifier) -> Unit = { dockWrapperModifier ->
        Box(
            modifier =
            dockWrapperModifier
                .then(
                    if (bookDockWidthDp != null) {
                        Modifier.widthIn(max = bookDockWidthDp)
                    } else {
                        Modifier
                    },
                )
                .fillMaxWidth()
                .onSizeChanged { dockHeightPx = it.height }
                .then(
                    if (bookDockWidthDp != null) {
                        Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.Start)
                    } else {
                        Modifier.safeBottomBarPadding()
                    },
                )
                .padding(horizontal = panelGap, vertical = canopyVerticalMargin),
        ) {
            var dockSurfaceHeightPx by remember { mutableIntStateOf(0) }
            ShellBottomBarContainer(
                minHeight = dockBarHeight,
                color = cs.surfaceContainerHigh,
                shape = capsuleShape,
                cornerRadius = state.layout.navIndicatorRadius.topStart,
                border = capsuleBorder,
                tonalElevation = chromeElevation,
                shadowElevation = chromeElevation,
                applySystemBarPadding = false,
                applySurfaceTreatment = true,
                verticalArrangement = Arrangement.Center,
                clampToBookLeadingPane = false,
                availableWidthDpOverride = dockAvailableWidthDp,
                containerModifier = Modifier
                    .onSizeChanged { dockSurfaceHeightPx = it.height }
                    .testTag("shell_orbital_dock"),
            ) {
                val dockDensity = LocalLinkpointDensity.current
                val dockVerticalPadding = dockDensity.microSpacing
                val dockTabVerticalPadding = dockDensity.compactSpacing
                val measuredDockSurfaceHeight = if (dockSurfaceHeightPx > 0) {
                    with(density) { dockSurfaceHeightPx.toDp() }
                } else {
                    0.dp
                }
                val dockEndcapHorizontalInset = rememberFloatingCapsuleDockHorizontalInset(
                    dockBarHeight = dockBarHeight,
                    tabVerticalPadding = dockTabVerticalPadding,
                    dockVerticalPadding = dockVerticalPadding,
                    minHorizontalPadding = dockDensity.compactSpacing,
                    measuredDockHeight = measuredDockSurfaceHeight,
                    iconSize = 18.dp,
                )
                AdaptiveCompactNavBar(
                    items = state.navLayout.compactItems,
                    selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                    contentPadding = PaddingValues(
                        horizontal = dockEndcapHorizontalInset,
                        vertical = dockVerticalPadding,
                    ),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 8.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    forceScroll = forceScrollBookDock,
                    overflowFadeColor = cs.surfaceContainerHigh,
                    overflowChevronInset = dockEndcapHorizontalInset,
                    overflowLabelCasing = ShellTabLabelCasing.UPPERCASE,
                ) { dest, itemModifier, isScrollable ->
                    val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                    val badgeCount = state.badgeCount(dest)
                    Column(
                        modifier =
                        itemModifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(capsuleShape)
                            .orbitalNavPillBorder(
                                active = active,
                                chromeRuleWidth = chromeRuleWidth,
                                activeColor = accentBorderColor,
                                activeContainerColor = activePillContainerColor,
                                inactiveColor = inactivePillBorderColor,
                                shape = capsuleShape,
                            ).background(if (active) activePillContainerColor else Color.Transparent)
                            .shellTabSelectable(
                                selected = active,
                                shape = capsuleShape,
                                onClick = { state.onSelectDestination(dest) },
                            ).shellChatDropTarget(state, dest, capsuleShape)
                            .padding(vertical = dockTabVerticalPadding, horizontal = if (isScrollable) dockDensity.listSpacing else 2.dp)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ShellBadgedTabIcon(
                            destination = dest,
                            badgeCount = badgeCount,
                            tint = if (active) cs.onPrimaryContainer else inactiveTabColor,
                            iconSize = 18.dp,
                            active = active,
                        )
                        Text(
                            text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) cs.onPrimaryContainer else inactiveTabColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (floatOverWorld) {
        val floatingInsets = PaddingValues(
            start = startInset,
            top = floatingTopInset,
            end = 0.dp,
            bottom = bottomInset,
        )
        val canopyCoversLeadingPaneOnly = isHorizontalSplit &&
            (useStartRail || bookLeadingPaneWidthDp != null)
        val dockCoversLeadingPaneOnly = state.isSplitCockpitOpen &&
            state.splitMode == SplitCockpitMode.BOOK &&
            bookDockWidthDp != null
        val coveredSafeAreaSides = resolveFloatingChromeCoveredSafeAreaSides(
            hasTopOverlayInset = floatingTopInset > 0.dp,
            hasBottomOverlayInset = bottomInset > 0.dp,
            hasStartOverlayInset = startInset > 0.dp,
            topCoversLeadingPaneOnly = canopyCoversLeadingPaneOnly,
            bottomCoversLeadingPaneOnly = dockCoversLeadingPaneOnly,
        )
        val coveredSafeAreaInsets = coveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
        CompositionLocalProvider(LocalShellCompactHeightPolicy provides effectiveCompactPolicy) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .then(
                            if (coveredSafeAreaInsets != null) {
                                Modifier.consumeWindowInsets(coveredSafeAreaInsets)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    CompositionLocalProvider(
                        LocalShellOverlayInsets provides floatingInsets,
                        LocalShellTopLeadingClearance provides topLeadingClearance,
                        LocalShellLeadingPaneBottomDock provides (!imeVisible && bookDockWidthDp != null),
                        LocalRenderedNavChromeMode provides renderedNavChromeMode,
                    ) {
                        content()
                    }
                }
                if (useStartRail) {
                    orbitalRail(
                        Modifier
                            .align(Alignment.CenterStart)
                            .onSizeChanged { startRailWidthPx = it.width },
                    )
                    if (effectiveCompactPolicy.mergeHeaderIntoRail) {
                        if (mergedBannerActive) {
                            val mergedBannerMaxWidthDp = resolveBookLeadingPaneCanopyMaxWidth(
                                bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                                useStartRail = true,
                                startRailWidthDp = startInset,
                            )
                            Box(
                                modifier = Modifier.bookLeadingPaneOverlayHost(
                                    boxScope = this,
                                    bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                                    bookAlignment = Alignment.TopStart,
                                    defaultAlignment = Alignment.TopStart,
                                    startOffsetDp = startInset,
                                    verticalSafeAreaSide = WindowInsetsSides.Top,
                                    applySafeAreaPadding = true,
                                    startEdgeCovered = true,
                                    onSizeChanged = { mergedBannerHeightPx = it.height },
                                ),
                            ) {
                                // Banner stays owned by ShellTopBarFrame even when the
                                // header merges into the rail and no canopy renders;
                                // empty content keeps this banner-only.
                                ShellTopBarFrame(
                                    host = state.host,
                                    applyStatusBarsPadding = false,
                                    clampToBookLeadingPane = false,
                                    availableWidthDpOverride = mergedBannerMaxWidthDp,
                                ) {}
                            }
                        }
                    } else {
                        val wideCanopyMaxWidth = resolveOrbitalWideCanopyMaxWidth(
                            splitMode = state.splitMode,
                            viewportWidthDp = state.viewportWidthDp,
                            startInset = startInset,
                            horizontalPadding = panelGap * 2,
                            isSplitCockpitOpen = state.isSplitCockpitOpen,
                            bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                        )
                        val wideCanopyReservedLeadingWidthDp = if (bookLeadingPaneWidthDp != null) {
                            panelGap
                        } else {
                            (windowWidthDp - wideCanopyMaxWidth).coerceAtLeast(0.dp)
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = startInset)
                                .onSizeChanged {
                                    canopyHeightPx = it.height
                                    canopyWidthPx = it.width
                                }
                                .then(
                                    if (bookLeadingPaneWidthDp != null) {
                                        Modifier.safeBookLeadingTopBarPadding(useStartRail = true)
                                    } else {
                                        Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.End)
                                    },
                                )
                                .onSizeChanged { canopyWidthPx = it.width }
                                .padding(horizontal = panelGap, vertical = canopyVerticalMargin)
                                .widthIn(max = wideCanopyMaxWidth),
                        ) {
                            orbitalCanopy(
                                Modifier,
                                wideCanopyReservedLeadingWidthDp,
                                if (bookLeadingPaneWidthDp != null) wideCanopyMaxWidth else null,
                            )
                        }
                    }
                } else {
                    val compactCanopyReservedLeadingWidthDp = if (bookLeadingPaneWidthDp != null) {
                        panelGap
                    } else {
                        0.dp
                    }
                    Box(
                        modifier = Modifier
                            .align(if (bookLeadingPaneWidthDp != null) Alignment.TopStart else Alignment.TopCenter)
                            .then(
                                if (bookLeadingPaneWidthDp != null) {
                                    Modifier.widthIn(max = bookLeadingPaneWidthDp)
                                } else {
                                    Modifier
                                },
                            )
                            .fillMaxWidth()
                            .onSizeChanged { canopyHeightPx = it.height }
                            .then(
                                if (bookLeadingPaneWidthDp != null) {
                                    Modifier.safeBookLeadingTopBarPadding(useStartRail = false)
                                } else {
                                    Modifier.safeTopBarPadding()
                                },
                            )
                            .padding(horizontal = panelGap, vertical = canopyVerticalMargin),
                    ) {
                        orbitalCanopy(Modifier, compactCanopyReservedLeadingWidthDp, bookLeadingPaneWidthDp)
                    }
                    if (!imeVisible) {
                        orbitalDock(
                            Modifier.align(
                                if (bookDockWidthDp != null) Alignment.BottomStart else Alignment.BottomCenter,
                            ),
                        )
                    }
                }
                val snackbarWindowInsets = when {
                    bottomInset > 0.dp -> safeSnackbarInsets().only(WindowInsetsSides.Horizontal)
                    useStartRail -> safeSnackbarInsets().only(WindowInsetsSides.Bottom + WindowInsetsSides.End)
                    else -> safeSnackbarInsets()
                }
                LinkpointSnackbarHost(
                    hostState = state.snack,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = startInset, bottom = bottomInset),
                    windowInsets = snackbarWindowInsets,
                    applyWorldBottomClearance = true,
                )
            }
        }
    } else {
        CompositionLocalProvider(
            LocalShellCompactHeightPolicy provides effectiveCompactPolicy,
            LocalRenderedNavChromeMode provides renderedNavChromeMode,
        ) {
            Row(Modifier.fillMaxSize().background(cs.background)) {
                if (useStartRail) {
                    orbitalRail(Modifier.onSizeChanged { startRailWidthPx = it.width })
                }

                ShellScaffoldFrame(
                    state = state,
                    modifier = Modifier.weight(1f),
                    containerColor = cs.background,
                    consumeStartInsetForRail = useStartRail,
                    topBar = {
                        val nonWorldStartRailWidthDp = if (useStartRail) {
                            if (startRailWidthPx > 0) {
                                with(density) { startRailWidthPx.toDp() }
                            } else {
                                adaptiveRailWidth + panelGap
                            }
                        } else {
                            0.dp
                        }
                        val canopyBookMaxWidthDp = resolveBookLeadingPaneCanopyMaxWidth(
                            bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                            useStartRail = useStartRail,
                            startRailWidthDp = nonWorldStartRailWidthDp,
                        )
                        val canopyBookModifier = if (canopyBookMaxWidthDp != null) {
                            Modifier.widthIn(max = canopyBookMaxWidthDp)
                        } else {
                            Modifier
                        }
                        val nonWorldReservedLeadingWidthDp = when {
                            canopyBookMaxWidthDp != null -> panelGap * 2
                            useStartRail -> (adaptiveRailWidth + chromeRuleWidth).coerceAtLeast(0.dp)
                            else -> 0.dp
                        }
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Box(modifier = canopyBookModifier) {
                                orbitalCanopy(
                                    Modifier
                                        .then(
                                            when {
                                                canopyBookMaxWidthDp != null ->
                                                    Modifier.safeBookLeadingTopBarPadding(useStartRail = useStartRail)

                                                useStartRail ->
                                                    Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.End)

                                                else -> Modifier.safeTopBarPadding()
                                            },
                                        )
                                        .padding(horizontal = panelGap, vertical = canopyVerticalMargin),
                                    nonWorldReservedLeadingWidthDp,
                                    canopyBookMaxWidthDp,
                                )
                            }
                        }
                    },
                    bottomBar = if (useStartRail) {
                        null
                    } else {
                        {
                            val dockBookModifier = if (bookLeadingPaneWidthDp != null) {
                                Modifier.widthIn(max = bookLeadingPaneWidthDp)
                            } else {
                                Modifier
                            }
                            Box(modifier = Modifier.fillMaxWidth()) {
                                orbitalDock(dockBookModifier)
                            }
                        }
                    },
                    content = content,
                )
            }
        }
    }
}

/**
 * Computes the radius-aware horizontal endcap padding and overflow chevron inset for the
 * floating Orbital HUD `999.dp` capsule bottom dock so concentric pill tabs and `16.dp` overflow
 * chevrons clear the semicircular endcaps across all density tiers and font scales.
 */
internal fun resolveOrbitalDockCapsuleHorizontalInset(
    dockBarHeight: Dp,
    tabVerticalPadding: Dp,
    dockVerticalPadding: Dp,
    labelLineHeight: Dp,
    minHorizontalPadding: Dp,
    iconSize: Dp = 18.dp,
    minTabHeight: Dp = 48.dp,
): Dp = resolveFloatingCapsuleDockHorizontalInset(
    dockBarHeight = dockBarHeight,
    tabVerticalPadding = tabVerticalPadding,
    dockVerticalPadding = dockVerticalPadding,
    labelLineHeight = labelLineHeight,
    minHorizontalPadding = minHorizontalPadding,
    iconSize = iconSize,
    minTabHeight = minTabHeight,
)

@Composable
private fun rememberOrbitalRailBaseWidth(
    state: ShellChromeState,
    preferSlimWorldRail: Boolean,
): Dp {
    val fallbackWindowWidth = rememberWindowWidthDp()
    val activeViewportWidth = state.viewportWidthDp?.takeIf { it > 0.dp } ?: fallbackWindowWidth
    return resolvePackRailBaseWidthForViewport(
        packGeometry = state.packGeometry,
        viewportWidthDp = activeViewportWidth,
        preferSlimWorldRail = preferSlimWorldRail,
    )
}

@Composable
private fun Modifier.orbitalNavPillBorder(
    active: Boolean,
    chromeRuleWidth: Dp,
    activeColor: Color,
    activeContainerColor: Color,
    inactiveColor: Color,
    shape: Shape,
): Modifier = this.themedBorder(
    color = if (active) activeColor else inactiveColor,
    width = if (active) (chromeRuleWidth * 1.5f).coerceAtLeast(1.5.dp) else chromeRuleWidth,
    shape = shape,
    containerColor = if (active) activeContainerColor else null,
)
