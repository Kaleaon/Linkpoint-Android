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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.CyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.PanelDividerRule
import app.linkpoint.viewer.ui.components.PipBoyBracketedLabel
import app.linkpoint.viewer.ui.components.PipBoyHeaderTelemetryRule
import app.linkpoint.viewer.ui.components.PipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.StargateTacticalColors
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
import app.linkpoint.viewer.ui.components.pipBoyTacticalPanelFrame
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberThemedChromeSurfaceDecoration
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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
    primaryTopChrome: (@Composable () -> Unit)? = null,
    primaryBottomChrome: (@Composable () -> Unit)? = null,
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
    val inventoryHostContext = InventoryHostContext(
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
    val isBookMode = splitMode == SplitCockpitMode.BOOK
    val isTabletopMode = splitMode == SplitCockpitMode.TABLETOP
    val isPortraitStackedMode = splitMode == SplitCockpitMode.PORTRAIT_STACKED
    val isVerticalSplit = isTabletopMode || isPortraitStackedMode
    val useCompactSplitChrome = isBookMode || isTabletopMode || isPortraitStackedMode
    val useHeaderCollapse = useCompactSplitChrome || splitMode == SplitCockpitMode.WIDE_HORIZONTAL
    val headerCollapseAction = if (useHeaderCollapse && sidePaneVisible) onToggleSidePaneVisible else null
    val headerCollapseIcon: ImageVector =
        if (isVerticalSplit) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronRight
    val imeVisible = rememberEffectiveImeVisible()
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
    val chrome = resolveNonWorldSplitChromeTokens(
        pack = pack,
        look = look,
        cs = cs,
        lp = lp,
        glassEnabled = glassEnabled,
        reducedMotion = reducedMotion,
        effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast,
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
        NonWorldSidePaneToggleControl(
            isHorizontalBar = false,
            sidePaneVisible = sidePaneVisible,
            onToggleSidePaneVisible = onToggleSidePaneVisible,
            chrome = chrome,
        )
    }

    val sidePaneToggleBar: @Composable () -> Unit = {
        NonWorldSidePaneToggleControl(
            isHorizontalBar = true,
            sidePaneVisible = sidePaneVisible,
            onToggleSidePaneVisible = onToggleSidePaneVisible,
            chrome = chrome,
        )
    }

    val verticalBorderColor = chrome.dividerColor
    val horizontalHingeDividerColor = chrome.dividerColor
    val hingeSpacerModifier = chrome.hingeSpacerModifier(cs = cs, look = look)
    val tabletopHingeCenter = chrome.tabletopHingeCenter(
        effectiveDestination = effectiveDestination,
        cs = cs,
    )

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
        onPrimaryFocusChanged = { primaryPaneHasFocus = it },
        onSecondaryFocusChanged = { secondaryPaneHasFocus = it },
        primaryContent = { paneModifier ->
            BoxWithConstraints(
                modifier = paneModifier
                    .testTag("non_world_split_primary_pane"),
            ) {
                val primaryPaneAvailableWidthDp = maxWidth.takeIf { constraints.hasBoundedWidth }
                Column(modifier = Modifier.fillMaxSize()) {
                    if (primaryTopChrome != null) {
                        if (primaryPaneAvailableWidthDp != null) {
                            CompositionLocalProvider(
                                LocalCompactNavBarAvailableWidth provides primaryPaneAvailableWidthDp,
                            ) {
                                primaryTopChrome()
                            }
                        } else {
                            primaryTopChrome()
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        wrappedPrimaryContent()
                    }
                    if (primaryBottomChrome != null) {
                        if (primaryPaneAvailableWidthDp != null) {
                            CompositionLocalProvider(
                                LocalCompactNavBarAvailableWidth provides primaryPaneAvailableWidthDp,
                            ) {
                                primaryBottomChrome()
                            }
                        } else {
                            primaryBottomChrome()
                        }
                    }
                }
            }
        },
        secondaryContent = { paneModifier ->
            CompositionLocalProvider(
                LocalNonWorldSplitSelection provides selectionState,
                LocalInSplitCockpitPane provides true,
            ) {
                Box(
                    modifier = paneModifier
                        .testTag("non_world_split_secondary_pane")
                        .safeAreaChromePadding(secondarySafeAreaEdges),
                ) {
                    if (isDualPaneInventoryActive) {
                        NonWorldSplitDualPaneInventoryHost(
                            host = host,
                            onCollapseSidePane = headerCollapseAction,
                            collapseIcon = headerCollapseIcon,
                        )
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

private data class NonWorldSplitChromeTokens(
    val pack: LayoutPack,
    val look: ResolvedLook,
    val cs: ColorScheme,
    val isStargate: Boolean,
    val isCyberpunk: Boolean,
    val isArtDeco: Boolean,
    val isPipBoy: Boolean,
    val useFrostedChrome: Boolean,
    val effectiveHighContrast: Boolean,
    val stargateColors: StargateTacticalColors?,
    val cyberpunkColors: CyberpunkTacticalColors?,
    val artDecoStyle: ArtDecoMetallicStyle?,
    val pipBoyColors: PipBoyTelemetryColors?,
    val pipBoyDividerColor: Color?,
) {
    val usesPanelSurfaceToggle: Boolean
        get() = isStargate || isCyberpunk || isArtDeco || isPipBoy

    val dividerColor: Color
        get() {
            val artDecoDividerColor = artDecoStyle?.perimeterColor ?: artDecoStyle?.solidColor
            return stargateColors?.divider
                ?: cyberpunkColors?.divider
                ?: artDecoDividerColor
                ?: pipBoyDividerColor
                ?: Color.Unspecified
        }

    fun hingeSpacerModifier(
        cs: ColorScheme,
        look: ResolvedLook,
    ): Modifier = when {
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

        pipBoyColors != null -> Modifier.pipBoyTacticalPanelFrame(
            enabled = true,
            color = pipBoyDividerColor ?: pipBoyColors.border,
            armLength = 6.dp,
            strokeWidth = 1.5.dp,
        )

        else -> Modifier
    }

    fun tabletopHingeCenter(
        effectiveDestination: NavDestination,
        cs: ColorScheme,
    ): (@Composable BoxScope.() -> Unit)? = when {
        stargateColors != null -> {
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
        }

        pipBoyColors != null -> {
            {
                PipBoyHeaderTelemetryRule(
                    activeIndex = resolveNonWorldSplitPipBoyHingeTelemetryIndex(effectiveDestination),
                    accentColor = cs.primary,
                    surfaceBackground = cs.background,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth(0.4f)
                        .height(4.dp)
                        .testTag("non_world_split_hinge_pipboy_telemetry_rule")
                        .clearAndSetSemantics {},
                )
            }
        }

        else -> null
    }
}

private fun resolveNonWorldSplitChromeTokens(
    pack: LayoutPack,
    look: ResolvedLook,
    cs: ColorScheme,
    lp: LinkpointColors,
    glassEnabled: Boolean,
    reducedMotion: Boolean,
    effectiveHighContrast: Boolean,
): NonWorldSplitChromeTokens {
    val isStargate = pack.navChrome == NavChrome.STARGATE_COMMAND
    val isCyberpunk = pack.navChrome == NavChrome.CYBERPUNK
    val isArtDeco = pack.navChrome == NavChrome.LEFT_RAIL
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val useFrostedChrome = resolveFrostedSplitChrome(
        pack = pack,
        glassEnabled = glassEnabled,
        highContrast = look.highContrast,
    )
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
    val pipBoyColors = resolveNonWorldSplitPipBoyColors(
        navChrome = pack.navChrome,
        colorScheme = cs,
        accentColor = cs.primary,
        surfaceBackground = look.panelSurface,
        highContrast = effectiveHighContrast,
    )
    val pipBoyDividerColor = if (isPipBoy) {
        resolvePipBoyTacticalAccentColor(
            accentColor = cs.primary,
            surfaceBackground = cs.background,
            highContrast = effectiveHighContrast,
        )
    } else {
        null
    }
    return NonWorldSplitChromeTokens(
        pack = pack,
        look = look,
        cs = cs,
        isStargate = isStargate,
        isCyberpunk = isCyberpunk,
        isArtDeco = isArtDeco,
        isPipBoy = isPipBoy,
        useFrostedChrome = useFrostedChrome,
        effectiveHighContrast = effectiveHighContrast,
        stargateColors = stargateColors,
        cyberpunkColors = cyberpunkColors,
        artDecoStyle = artDecoStyle,
        pipBoyColors = pipBoyColors,
        pipBoyDividerColor = pipBoyDividerColor,
    )
}

@Composable
private fun NonWorldSidePaneToggleControl(
    isHorizontalBar: Boolean,
    sidePaneVisible: Boolean,
    onToggleSidePaneVisible: () -> Unit,
    chrome: NonWorldSplitChromeTokens,
) {
    val toggleBackground = if (chrome.usesPanelSurfaceToggle) chrome.look.panelSurface else chrome.cs.surfaceContainerLow
    val toggleFrameStyle = resolveNonWorldSplitToggleFrameStyle(navChrome = chrome.pack.navChrome)
    val toggleShape = toggleFrameStyle.shape
    val surfaceModifier = if (chrome.useFrostedChrome) {
        Modifier.rememberThemedChromeSurfaceDecoration(
            pack = chrome.pack,
            accentColor = chrome.cs.primary,
            colorScheme = chrome.cs,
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
            .background(toggleBackground, toggleShape)
    }
    val frameModifier = when {
        chrome.stargateColors != null -> Modifier.stargateTacticalFrame(
            borderColor = chrome.stargateColors.border,
            chevronColor = chrome.stargateColors.chevronActive,
            chamferSize = toggleFrameStyle.chamferSize,
            showChevronNotches = false,
            highContrast = chrome.effectiveHighContrast,
        )

        chrome.isCyberpunk -> Modifier.cyberpunkTacticalFrameForSurface(
            accentColor = chrome.cs.primary,
            containerColor = toggleBackground,
            colorScheme = chrome.cs,
            cutSize = toggleFrameStyle.chamferSize,
            showTopEdgeTicks = false,
            highContrast = chrome.look.highContrast,
        )

        chrome.artDecoStyle != null -> Modifier.artDecoSteppedFrame(style = chrome.artDecoStyle)

        chrome.pipBoyColors != null -> Modifier.pipBoyTacticalPanelFrame(
            enabled = true,
            color = chrome.pipBoyColors.border,
            armLength = 8.dp,
            strokeWidth = 1.5.dp,
        )

        else -> Modifier
    }
    val toggleSound = if (sidePaneVisible) {
        UiInteractionSound.DRAWER_CLOSE
    } else {
        UiInteractionSound.DRAWER_OPEN
    }
    val sizeModifier = if (isHorizontalBar) {
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
    } else {
        Modifier
            .width(48.dp)
            .fillMaxHeight()
    }
    Box(
        modifier = sizeModifier
            .then(surfaceModifier)
            .then(frameModifier)
            .themedAudioClickable(drawBorder = false, role = Role.Button, sound = toggleSound) { onToggleSidePaneVisible() }
            .linkpointExpandableState(
                expanded = sidePaneVisible,
                expandedStateLabel = stringResource(UiComponentsR.string.a11y_state_expanded),
                collapsedStateLabel = stringResource(UiComponentsR.string.a11y_state_collapsed),
            )
            .testTag("non_world_side_pane_toggle"),
        contentAlignment = Alignment.Center,
    ) {
        FrostedBackdropScope(
            active = chrome.useFrostedChrome,
            containerTint = chrome.cs.surfaceContainerHigh,
            rawContentColor = chrome.look.liquidGlassForeground,
            glassAlpha = 0.82f,
            refractionStrength = 0.95f,
        ) {
            val contentCs = MaterialTheme.colorScheme
            val telemetryContent: @Composable () -> Unit = {
                if (chrome.stargateColors != null) {
                    StargateChevronTelemetryAccent(
                        activeIndex = if (sidePaneVisible) 2 else 0,
                        chevronCount = 3,
                        accentColor = contentCs.primary,
                        surfaceBackground = toggleBackground,
                        modifier = Modifier
                            .width(32.dp)
                            .height(5.dp)
                            .testTag("non_world_split_stargate_chevron_accent"),
                    )
                } else if (chrome.pipBoyColors != null) {
                    PipBoyHeaderTelemetryRule(
                        activeIndex = if (sidePaneVisible) 2 else 0,
                        segmentCount = 3,
                        accentColor = contentCs.primary,
                        surfaceBackground = toggleBackground,
                        modifier = Modifier
                            .width(32.dp)
                            .height(4.dp)
                            .testTag("non_world_split_pipboy_telemetry_rule")
                            .clearAndSetSemantics {},
                    )
                }
            }
            val chevronIcon: @Composable () -> Unit = {
                val imageVector = when {
                    isHorizontalBar && sidePaneVisible -> LinkpointIcons.Nav.ChevronDown
                    isHorizontalBar -> LinkpointIcons.Nav.ChevronUp
                    sidePaneVisible -> LinkpointIcons.Nav.ChevronRight
                    else -> LinkpointIcons.Nav.ChevronLeft
                }
                Icon(
                    imageVector = imageVector,
                    contentDescription = stringResource(
                        if (sidePaneVisible) {
                            R.string.shell_side_pane_hide
                        } else {
                            R.string.shell_side_pane_show
                        },
                    ),
                    tint = if (chrome.useFrostedChrome) {
                        LocalContentColor.current
                    } else {
                        chrome.stargateColors?.labelColor
                            ?: chrome.cyberpunkColors?.labelColor
                            ?: chrome.artDecoStyle?.solidColor
                            ?: chrome.pipBoyColors?.border
                            ?: contentCs.onSurfaceVariant
                    },
                )
            }
            if (isHorizontalBar) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(chrome.look.densityTokens.listSpacing),
                ) {
                    telemetryContent()
                    chevronIcon()
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(chrome.look.densityTokens.listSpacing),
                ) {
                    telemetryContent()
                    chevronIcon()
                }
            }
        }
    }
}

@Composable
private fun NonWorldSplitDualPaneInventoryHost(
    host: ViewerHost,
    onCollapseSidePane: (() -> Unit)?,
    collapseIcon: ImageVector?,
) {
    CompositionLocalProvider(
        LocalInventoryHostContext provides InventoryHostContext(
            canToggleDualPane = false,
            isDualPaneActive = true,
            onToggleDualPane = { host.inventoryPaneCoordinator.setDualPaneEnabled(false) },
            canOpenNewWindow = true,
            hasMultipleWindows = true,
            onOpenNewWindow = { host.openNewInventoryWindow() },
            onCloseAllWindows = { host.closeAllInventoryWindows() },
            onCollapseSidePane = onCollapseSidePane,
            collapseIcon = collapseIcon,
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
}

@Composable
internal fun SidePaneCollapseButton(
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = LinkpointIcons.Nav.ChevronRight,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    ThemedIconButton(
        onClick = onCollapse,
        sound = UiInteractionSound.DRAWER_CLOSE,
        stateDescription = stringResource(UiComponentsR.string.a11y_state_expanded),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("non_world_side_pane_toggle"),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = stringResource(R.string.shell_side_pane_hide),
            tint = tint,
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
    val privacy = rememberDetailInspectorPrivacyPolicy(host)
    val hiddenLocationLabel = stringResource(UiComponentsR.string.shell_root_location_hidden)
    val redactedRegionName = privacy.redactRegionName(
        rawRegionName = region?.name,
        hiddenFallback = hiddenLocationLabel,
    )
    val redactedParcelName = privacy.redactParcelName(
        rawParcelName = parcel?.name,
        hiddenFallback = hiddenLocationLabel,
    )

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
            redactedRegionName,
            "",
        )

        NavDestination.INVENTORY -> Triple(
            stringResource(R.string.tab_inventory),
            host.activeAccountLabel(),
            redactedRegionName,
        )

        NavDestination.RADAR -> Triple(
            stringResource(R.string.tab_radar),
            redactedRegionName,
            "",
        )

        NavDestination.MAP -> Triple(
            stringResource(R.string.tab_map),
            redactedRegionName,
            "",
        )

        NavDestination.OUTFITS -> Triple(
            stringResource(R.string.tab_outfits),
            host.activeAccountLabel(),
            redactedRegionName,
        )

        NavDestination.OBJECTS -> Triple(
            stringResource(R.string.tab_objects),
            redactedRegionName,
            redactedParcelName,
        )

        NavDestination.PARCEL -> Triple(
            stringResource(R.string.tab_parcel),
            redactedParcelName,
            "${parcel?.areaSqm ?: 0} m²",
        )

        NavDestination.TRANSACTIONS -> Triple(
            stringResource(R.string.dest_transactions_title),
            balance?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.lindenFallback(),
            redactedRegionName,
        )

        NavDestination.MUTE_LIST -> Triple(
            stringResource(R.string.tab_mute_list),
            "${mutes.size}",
            redactedRegionName,
        )

        else -> Triple(
            stringResource(destination.labelRes),
            redactedRegionName,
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
                    suppressOuterBorder = LocalLinkpointLook.current.look.card == CardStyle.RULE,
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
                                when {
                                    isDetailHydrating -> {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .compactChromeAdaptiveVerticalScroll(),
                                        ) {
                                            SkeletonDetail(modifier = Modifier.fillMaxWidth())
                                        }
                                    }

                                    destination == NavDestination.CHAT -> ChatDetailInspector(
                                        host = host,
                                        selectionState = selectionState,
                                        actionCoordinator = actionCoordinator,
                                        modifier = Modifier.fillMaxSize(),
                                    )

                                    destination == NavDestination.INVENTORY -> InventoryDetailInspector(
                                        host = host,
                                        selectionState = selectionState,
                                        actionCoordinator = actionCoordinator,
                                        attachConflictCoordinator = attachConflictCoordinator,
                                        modifier = Modifier.fillMaxSize(),
                                    )

                                    destination == NavDestination.OUTFITS -> OutfitsDetailInspector(
                                        host = host,
                                        selectionState = selectionState,
                                        actionCoordinator = actionCoordinator,
                                        attachConflictCoordinator = attachConflictCoordinator,
                                        modifier = Modifier.fillMaxSize(),
                                    )

                                    destination == NavDestination.OBJECTS -> ObjectsDetailInspector(
                                        host = host,
                                        selectionState = selectionState,
                                        actionCoordinator = actionCoordinator,
                                        modifier = Modifier.fillMaxSize(),
                                    )

                                    destination == NavDestination.PARCEL -> ParcelDetailInspector(
                                        host = host,
                                        selectionState = selectionState,
                                        modifier = Modifier.fillMaxSize(),
                                    )

                                    destination == NavDestination.TRANSACTIONS -> TransactionsDetailInspector(
                                        host = host,
                                        selectionState = selectionState,
                                        modifier = Modifier.fillMaxSize(),
                                    )

                                    destination == NavDestination.MUTE_LIST -> MuteListDetailInspector(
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

    val pack = LocalLinkpointLayout.current
    val radarLabel = stringResource(R.string.tab_radar)
    val mapLabel = stringResource(R.string.tab_map)
    val locale = Locale.getDefault()
    val formattedRadarLabel = if (pack.uppercaseHeaders) radarLabel.uppercase(locale) else radarLabel
    val formattedMapLabel = if (pack.uppercaseHeaders) mapLabel.uppercase(locale) else mapLabel
    val headerTitle = when (effectiveMode) {
        PersistentSidePaneMode.BOTH -> "$formattedRadarLabel · $formattedMapLabel"
        PersistentSidePaneMode.RADAR -> formattedRadarLabel
        PersistentSidePaneMode.MAP -> formattedMapLabel
    }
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
    val pipBoyColors = if (!useFrostedHeader) {
        resolveNonWorldSplitPipBoyColors(
            navChrome = pack.navChrome,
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

        pipBoyColors != null ->
            Modifier
                .background(look.panelSurface)
                .pipBoyTacticalPanelFrame(
                    enabled = true,
                    color = pipBoyColors.border,
                    armLength = 8.dp,
                    strokeWidth = 1.5.dp,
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
                } else if (pipBoyColors != null) {
                    PipBoyHeaderTelemetryRule(
                        activeIndex = resolvePersistentRadarMapChevronIndex(effectiveMode),
                        segmentCount = 3,
                        accentColor = headerCs.primary,
                        surfaceBackground = look.panelSurface,
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .testTag("persistent_radar_map_pipboy_telemetry_rule")
                            .clearAndSetSemantics {},
                    )
                }
                if (pipBoyColors != null) {
                    PipBoyBracketedLabel(
                        label = headerTitle,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = look.monoFontFamily,
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = pipBoyColors.border,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                        testTagValue = "persistent_pane_header_title",
                    )
                } else {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = stargateColors?.labelColor ?: headerCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("persistent_pane_header_title"),
                    )
                }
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
                            SidePaneCollapseButton(
                                onCollapse = onCollapseSidePane,
                                icon = collapseIcon,
                                tint = pipBoyColors?.border ?: MaterialTheme.colorScheme.onSurfaceVariant,
                            )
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
                                SidePaneCollapseButton(
                                    onCollapse = onCollapseSidePane,
                                    icon = collapseIcon,
                                    tint = pipBoyColors?.border ?: MaterialTheme.colorScheme.onSurfaceVariant,
                                )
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
