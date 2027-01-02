package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.media.ParcelVideoPlaybackState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSplitCockpitWorldPaneBounds
import app.linkpoint.viewer.ui.components.ParcelAudioBar
import app.linkpoint.viewer.ui.components.ParcelAudioBarLogic
import app.linkpoint.viewer.ui.components.QuickReplyToastHost
import app.linkpoint.viewer.ui.components.SplitCockpitWorldPaneBounds
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedScreenHeader
import app.linkpoint.viewer.ui.components.TopBarLocationCluster
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveCompactScreenHeaderHeightBounds
import app.linkpoint.viewer.ui.components.resolveHorizontalSplitWorldPaneBounds
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle

@Composable
internal fun RootSplitCockpitContent(
    host: ViewerHost,
    splitMode: SplitCockpitMode,
    horizontalSplitCockpitActive: Boolean =
        splitMode == SplitCockpitMode.WIDE_HORIZONTAL || splitMode == SplitCockpitMode.BOOK,
    currentPosture: WindowPostureState,
    containerOriginInWindow: Offset,
    containerMaxWidthPx: Float,
    containerMaxHeightPx: Float,
    worldWeight: Float,
    dockedWeight: Float,
    wideHorizontalSecondaryWidthDp: Dp? = null,
    mountWorldViewport: Boolean,
    splitPaneTab: SplitCockpitPane,
    focusRequestNonce: Int = 0,
    onReturnFocusToViewport: (() -> Unit)? = null,
    onSelectSplitPaneTab: (SplitCockpitPane) -> Unit,
    onOpenDockedPane: (SplitCockpitPane) -> Unit = onSelectSplitPaneTab,
    onCollapseSplitCockpit: () -> Unit,
    onNavigateToDestination: (NavDestination) -> Unit,
    onNavigateToMoreSubscreen: (String) -> Unit,
    toggleZen: () -> Unit,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
    onPopOutToWindow: ((SplitCockpitPane) -> Unit)? = null,
) {
    val dockedNavDest = splitPaneTab.toDockedNavDestination()
    val moreSubscreenKey = splitPaneTab.toMoreSubscreenKey()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val look = LocalLinkpointLook.current
    val splitDividerThicknessDp = resolveThemedDividerStyle(
        look = look,
        style = ThemedDividerStyle.SINGLE,
        highContrast = look.highContrast,
    ).thickness
    val floatingStartInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(layoutDirection).value
    val resolvedWideHorizontalGeometry = if (
        splitMode == SplitCockpitMode.WIDE_HORIZONTAL &&
        containerMaxWidthPx.isFinite() &&
        containerMaxWidthPx > 0f
    ) {
        resolveWideHorizontalSplitGeometry(
            containerWidthDp = with(density) { containerMaxWidthPx.toDp().value },
            floatingStartInsetDp = floatingStartInsetDp,
            dividerWidthDp = splitDividerThicknessDp.value,
        )
    } else {
        null
    }
    val effectiveWideHorizontalSecondaryWidthDp = wideHorizontalSecondaryWidthDp?.takeIf {
        splitMode == SplitCockpitMode.WIDE_HORIZONTAL && it.value.isFinite() && it > 0.dp
    } ?: resolvedWideHorizontalGeometry?.secondaryWidthDp?.takeIf { it > 0f }?.dp
    val wideHorizontalLeadingPaneWidthPx = when {
        splitMode != SplitCockpitMode.WIDE_HORIZONTAL || !containerMaxWidthPx.isFinite() || containerMaxWidthPx <= 0f -> null

        effectiveWideHorizontalSecondaryWidthDp != null -> {
            val dividerPx = with(density) { splitDividerThicknessDp.toPx() }
            val secondaryPx = with(density) { effectiveWideHorizontalSecondaryWidthDp.toPx() }
            (containerMaxWidthPx - dividerPx - secondaryPx).coerceAtLeast(0f)
        }

        else -> null
    }
    val isVerticalSplit = splitMode == SplitCockpitMode.TABLETOP || splitMode == SplitCockpitMode.PORTRAIT_STACKED
    val expandFullScreen: (() -> Unit)? =
        when {
            dockedNavDest != null -> {
                { onNavigateToDestination(dockedNavDest) }
            }

            moreSubscreenKey != null -> {
                { onNavigateToMoreSubscreen(moreSubscreenKey) }
            }

            else -> null
        }
    val imeVisible = rememberEffectiveImeVisible()
    var primaryPaneHasFocus by remember { mutableStateOf(false) }
    var secondaryPaneHasFocus by remember { mutableStateOf(false) }
    val effectiveSplitWeights = resolveSplitPaneWeights(
        splitMode = splitMode,
        imeVisible = imeVisible,
        primaryFocused = primaryPaneHasFocus,
        secondaryFocused = secondaryPaneHasFocus,
        defaultPrimaryWeight = worldWeight,
        defaultSecondaryWeight = dockedWeight,
    )
    val secondarySafeAreaEdges = when {
        isVerticalSplit && imeVisible -> WindowInsetsSides.Start + WindowInsetsSides.End
        isVerticalSplit -> WindowInsetsSides.Start + WindowInsetsSides.End + WindowInsetsSides.Bottom
        imeVisible -> WindowInsetsSides.Top + WindowInsetsSides.End
        else -> WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End
    }
    FoldableTwoPaneScaffold(
        splitMode = splitMode,
        posture = currentPosture,
        containerOriginInWindow = containerOriginInWindow,
        containerWidthPx = containerMaxWidthPx,
        containerHeightPx = containerMaxHeightPx,
        primaryWeight = effectiveSplitWeights.primaryWeight,
        secondaryWeight = effectiveSplitWeights.secondaryWeight,
        structuralPrimaryWeight = worldWeight,
        structuralSecondaryWeight = dockedWeight,
        tabletopFallbackPrimaryWeight = 0.5f,
        tabletopFallbackSecondaryWeight = 0.5f,
        bookFallbackPrimaryWeight = 0.5f,
        bookFallbackSecondaryWeight = 0.5f,
        wideHorizontalSecondaryWidthDp = effectiveWideHorizontalSecondaryWidthDp,
        onPrimaryFocusChanged = { primaryPaneHasFocus = it },
        onSecondaryFocusChanged = { secondaryPaneHasFocus = it },
        primaryContent = { paneModifier ->
            val primaryOverlay = LocalShellOverlayInsets.current
            var primaryCoveredSafeAreaSides: WindowInsetsSides? = null
            if (primaryOverlay.calculateTopPadding() > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Top) ?: WindowInsetsSides.Top
            }
            if (primaryOverlay.calculateStartPadding(layoutDirection) > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Start) ?: WindowInsetsSides.Start
            }
            if (primaryOverlay.calculateBottomPadding() > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Bottom) ?: WindowInsetsSides.Bottom
            }
            val primaryCoveredSafeAreaInsets = primaryCoveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
            val fallbackWorldPaneBounds = resolveHorizontalSplitWorldPaneBounds(
                isHorizontalSplitActive = horizontalSplitCockpitActive,
                containerOriginInWindow = containerOriginInWindow,
                containerWidthPx = containerMaxWidthPx,
                containerHeightPx = containerMaxHeightPx,
                worldWeight = effectiveSplitWeights.primaryWeight,
                layoutDirection = layoutDirection,
                leadingPaneWidthPx = wideHorizontalLeadingPaneWidthPx,
            )
            var measuredWorldPaneBounds by remember(horizontalSplitCockpitActive) {
                mutableStateOf<SplitCockpitWorldPaneBounds?>(null)
            }
            val publishedWorldPaneBounds = if (horizontalSplitCockpitActive) {
                measuredWorldPaneBounds ?: fallbackWorldPaneBounds
            } else {
                SplitCockpitWorldPaneBounds(isHorizontalSplitActive = false)
            }
            Box(
                paneModifier
                    .testTag("world_split_primary_pane")
                    .onGloballyPositioned { coords ->
                        if (horizontalSplitCockpitActive && coords.size.width > 0 && coords.size.height > 0) {
                            val origin = coords.positionInWindow()
                            val nextBounds = SplitCockpitWorldPaneBounds(
                                isHorizontalSplitActive = true,
                                leftPx = origin.x,
                                topPx = origin.y,
                                widthPx = coords.size.width.toFloat(),
                                heightPx = coords.size.height.toFloat(),
                            )
                            if (measuredWorldPaneBounds != nextBounds) {
                                measuredWorldPaneBounds = nextBounds
                            }
                        } else if (!horizontalSplitCockpitActive && measuredWorldPaneBounds != null) {
                            measuredWorldPaneBounds = null
                        }
                    }
                    .then(
                        if (primaryCoveredSafeAreaInsets != null) {
                            Modifier.consumeWindowInsets(primaryCoveredSafeAreaInsets)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                CompositionLocalProvider(
                    LocalSplitCockpitWorldPaneBounds provides publishedWorldPaneBounds,
                ) {
                    if (mountWorldViewport) {
                        worldViewport(true, false, toggleZen) {
                            onOpenDockedPane(SplitCockpitPane.CHAT)
                        }
                    }
                }
            }
        },
        secondaryContent = { paneModifier ->
            val secondaryOverlayPadding = LocalShellOverlayInsets.current
            Box(
                modifier = paneModifier
                    .testTag("world_split_secondary_pane")
                    .padding(secondaryOverlayPadding)
                    .safeAreaChromePadding(secondarySafeAreaEdges),
            ) {
                CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                    AdaptiveSplitCockpitPane(
                        host = host,
                        selected = splitPaneTab,
                        onSelect = onSelectSplitPaneTab,
                        onCollapse = onCollapseSplitCockpit,
                        onExpandFullScreen = expandFullScreen,
                        onPopOutToWindow = onPopOutToWindow?.let { callback -> { callback(splitPaneTab) } },
                        isStackedVertical = isVerticalSplit,
                        focusRequestNonce = focusRequestNonce,
                        onReturnFocusToViewport = onReturnFocusToViewport,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        },
    )
}

internal fun resolveOpenDockedPaneSound(
    wasZenMode: Boolean,
    wasSplitCockpitEnabled: Boolean,
    currentPane: SplitCockpitPane,
    targetPane: SplitCockpitPane,
): UiInteractionSound = when {
    wasZenMode || !wasSplitCockpitEnabled -> UiInteractionSound.DRAWER_OPEN
    currentPane != targetPane -> UiInteractionSound.TAB_SWITCH
    else -> UiInteractionSound.SELECTION_TICK
}

internal fun selectShellDestinationWithAudio(
    tapped: NavDestination,
    currentDestination: NavDestination,
    currentSplitPane: SplitCockpitPane,
    isSplitCockpitOpen: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit,
    performHaptic: (HapticEffect) -> Unit = {},
): ShellDestinationSelectionResult {
    val resolved =
        resolveShellDestinationSelection(
            tapped = tapped,
            currentDestination = currentDestination,
            currentSplitPane = currentSplitPane,
            isSplitCockpitOpen = isSplitCockpitOpen,
        )
    if (resolved.destination != currentDestination || resolved.splitPaneTab != currentSplitPane) {
        performUiAudio(UiInteractionSound.TAB_SWITCH)
        performHaptic(HapticEffect.SELECTION_TICK)
    }
    return resolved
}

internal fun shouldShowShellParcelAudioBar(
    destination: NavDestination,
    imeVisible: Boolean,
    availableHeightDp: Dp,
    audioState: ParcelAudioState,
    voiceState: VoiceSessionState,
    voicePttActive: Boolean,
    parcelVideoState: ParcelVideoPlaybackState = ParcelVideoPlaybackState(),
    suppressWorldFloatingOverlays: Boolean = false,
): Boolean {
    if (destination == NavDestination.WORLD && suppressWorldFloatingOverlays) {
        return false
    }
    if (!ParcelAudioBarLogic.shouldShowParcelAudioBar(imeVisible, availableHeightDp, audioState, parcelVideoState)) {
        return false
    }
    if (destination == NavDestination.CHAT && shouldShowChatVoiceBar(voiceState = voiceState, pttActive = voicePttActive)) {
        return false
    }
    return true
}

@Composable
internal fun ShellBodyWithOverlayInsets(
    host: ViewerHost,
    destination: NavDestination,
    shellHeight: Dp,
    splitMode: SplitCockpitMode = SplitCockpitMode.NONE,
    isSplitCockpitOpen: Boolean = false,
    suppressWorldFloatingOverlays: Boolean = false,
    content: @Composable () -> Unit,
) {
    val imeVisible = rememberEffectiveImeVisible()
    val parcelAudioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val voiceState by host.session.voice.state.collectAsStateWithLifecycle()
    val voicePttActive by host.session.voice.pttActive.collectAsStateWithLifecycle()
    val parcelVideoState by host.parcelVideo.state.collectAsStateWithLifecycle()
    val popOutVideoUrl by host.parcelVideo.popOutVideoUrl.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val overlayInsets = LocalShellOverlayInsets.current
    val topLeadingClearance = LocalShellTopLeadingClearance.current
    val topCenterClearance = LocalShellTopCenterClearance.current
    val layoutDirection = LocalLayoutDirection.current
    val isWorld = destination == NavDestination.WORLD
    val showParcelAudioBar = shouldShowShellParcelAudioBar(
        destination = destination,
        imeVisible = imeVisible,
        availableHeightDp = shellHeight,
        audioState = parcelAudioState,
        voiceState = voiceState,
        voicePttActive = voicePttActive,
        parcelVideoState = parcelVideoState,
        suppressWorldFloatingOverlays = suppressWorldFloatingOverlays,
    )
    popOutVideoUrl?.let { url ->
        ParcelVideoPlayerDialog(
            host = host,
            url = url,
            volume = audioSettings.effectiveMediaVolume,
            onDismiss = { host.parcelVideo.dismissPopOut() },
        )
    }
    if (isWorld) {
        var parcelAudioOverlayBottomPx by remember { mutableIntStateOf(0) }
        var parcelAudioOverlayWidthPx by remember { mutableIntStateOf(0) }
        var parcelAudioBarWidthPx by remember { mutableIntStateOf(0) }
        val density = LocalDensity.current
        val layout = LocalLinkpointLayout.current
        val look = LocalLinkpointLook.current
        val highContrast = LocalHighContrastEnabled.current
        val useStartRail = LocalShellCompactHeightPolicy.current.useStartRail
        val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(rememberWindowWidthDp())
        val splitDividerThicknessDp = resolveThemedDividerStyle(
            look = look,
            style = ThemedDividerStyle.SINGLE,
            highContrast = highContrast,
        ).thickness
        val worldOverlayStart = overlayInsets.calculateStartPadding(layoutDirection)
        val worldOverlayTop = overlayInsets.calculateTopPadding()
        val worldOverlayEnd = overlayInsets.calculateEndPadding(layoutDirection)
        val worldOverlayBottom = overlayInsets.calculateBottomPadding()
        val isHorizontalSplit = isSplitCockpitOpen &&
            (splitMode == SplitCockpitMode.BOOK || splitMode == SplitCockpitMode.WIDE_HORIZONTAL)
        val audioBarHorizontalMargin = if (LookResolver.usesFrostedCapsuleFloaterCorners(layout)) {
            LpLayoutModel.geometryFor(layout.key).panelGapDp.dp
        } else {
            0.dp
        }
        val useOrbitalWideCanopyCap = layout.navChrome == NavChrome.ORBITAL_HUD &&
            (useStartRail || worldOverlayStart > 0.dp)
        val useOrbitalWideCanopyClearance = useOrbitalWideCanopyCap &&
            !isHorizontalSplit &&
            bookLeadingPaneWidthDp == null &&
            worldOverlayTop <= 0.dp
        val useLiquidGlassWideCanopyCap = layout.navChrome == NavChrome.LIQUID_GLASS &&
            (useStartRail || worldOverlayStart > 0.dp) &&
            !isHorizontalSplit &&
            bookLeadingPaneWidthDp == null &&
            worldOverlayTop <= 0.dp
        val useTopLeadingClearanceForAudio = (topLeadingClearance.isActive && worldOverlayTop <= 0.dp) ||
            useOrbitalWideCanopyClearance
        val useTopCenterClearanceForAudio = (topCenterClearance.isActive && worldOverlayTop <= 0.dp) ||
            useLiquidGlassWideCanopyCap
        val effectiveWorldTopInset = if (
            showParcelAudioBar &&
            !useTopLeadingClearanceForAudio &&
            !useTopCenterClearanceForAudio
        ) {
            maxOf(worldOverlayTop, with(density) { parcelAudioOverlayBottomPx.toDp() })
        } else {
            worldOverlayTop
        }
        val effectiveTopLeadingClearance = if (showParcelAudioBar && useTopLeadingClearanceForAudio) {
            val measuredBottomDp = with(density) { parcelAudioOverlayBottomPx.toDp() }
            val measuredOccupiedWidthDp = when {
                parcelAudioOverlayWidthPx > 0 -> worldOverlayStart + with(density) { parcelAudioOverlayWidthPx.toDp() }
                topLeadingClearance.occupiedWidthDp > 0.dp -> topLeadingClearance.occupiedWidthDp
                useOrbitalWideCanopyClearance -> worldOverlayStart + ORBITAL_WIDE_CANOPY_MAX_WIDTH + audioBarHorizontalMargin * 2
                else -> topLeadingClearance.occupiedWidthDp
            }
            val resolvedHeightDp = maxOf(topLeadingClearance.heightDp, measuredBottomDp)
            val resolvedOccupiedWidthDp = maxOf(topLeadingClearance.occupiedWidthDp, measuredOccupiedWidthDp)
            if (resolvedHeightDp > 0.dp && resolvedOccupiedWidthDp > 0.dp) {
                ShellTopLeadingClearance(
                    heightDp = resolvedHeightDp,
                    occupiedWidthDp = resolvedOccupiedWidthDp,
                    contentStartOffsetDp = if (topLeadingClearance.isActive) {
                        topLeadingClearance.contentStartOffsetDp
                    } else {
                        worldOverlayStart
                    },
                    includesTopSafeArea = if (topLeadingClearance.isActive) {
                        topLeadingClearance.includesTopSafeArea
                    } else {
                        true
                    },
                )
            } else {
                topLeadingClearance
            }
        } else {
            topLeadingClearance
        }
        val effectiveTopCenterClearance = if (showParcelAudioBar && useTopCenterClearanceForAudio) {
            val measuredBottomDp = with(density) { parcelAudioOverlayBottomPx.toDp() }
            val measuredAudioWidthDp = when {
                parcelAudioBarWidthPx > 0 -> with(density) { parcelAudioBarWidthPx.toDp() }
                topCenterClearance.occupiedWidthDp > 0.dp -> topCenterClearance.occupiedWidthDp
                else -> LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH
            }
            val resolvedHeightDp = maxOf(topCenterClearance.heightDp, measuredBottomDp)
            val resolvedWidthDp = maxOf(topCenterClearance.occupiedWidthDp, measuredAudioWidthDp)
            if (resolvedHeightDp > 0.dp && resolvedWidthDp > 0.dp) {
                ShellTopCenterClearance(
                    heightDp = resolvedHeightDp,
                    occupiedWidthDp = resolvedWidthDp,
                    contentStartOffsetDp = if (topCenterClearance.isActive) {
                        topCenterClearance.contentStartOffsetDp
                    } else {
                        worldOverlayStart
                    },
                    includesTopSafeArea = true,
                )
            } else {
                topCenterClearance
            }
        } else {
            topCenterClearance
        }
        val topLeadingClearanceReporter = LocalShellTopLeadingClearanceReporter.current
        val topCenterClearanceReporter = LocalShellTopCenterClearanceReporter.current
        if (useTopLeadingClearanceForAudio && showParcelAudioBar) {
            DisposableEffect(topLeadingClearanceReporter, effectiveTopLeadingClearance) {
                topLeadingClearanceReporter?.invoke(effectiveTopLeadingClearance)
                onDispose {
                    topLeadingClearanceReporter?.invoke(topLeadingClearance)
                }
            }
        }
        if (useTopCenterClearanceForAudio && showParcelAudioBar) {
            DisposableEffect(topCenterClearanceReporter, effectiveTopCenterClearance) {
                topCenterClearanceReporter?.invoke(effectiveTopCenterClearance)
                onDispose {
                    topCenterClearanceReporter?.invoke(topCenterClearance)
                }
            }
        }
        val worldContentOverlayInsets = if (effectiveWorldTopInset != worldOverlayTop) {
            PaddingValues(
                start = worldOverlayStart,
                top = effectiveWorldTopInset,
                end = worldOverlayEnd,
                bottom = worldOverlayBottom,
            )
        } else {
            overlayInsets
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalShellOverlayInsets provides worldContentOverlayInsets,
                LocalShellTopLeadingClearance provides effectiveTopLeadingClearance,
                LocalShellTopCenterClearance provides effectiveTopCenterClearance,
            ) {
                content()
            }
            if (showParcelAudioBar) {
                val leadingPaneWidthDp = resolveHorizontalSplitLeadingPaneWidthDp(
                    splitMode = splitMode,
                    isSplitCockpitOpen = isSplitCockpitOpen,
                    containerWidthDp = maxWidth.takeIf { it.isFinite },
                    bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                    dividerWidthDp = splitDividerThicknessDp,
                    floatingStartInsetDp = worldOverlayStart,
                )
                val parcelAudioTopOffset = when {
                    useTopLeadingClearanceForAudio -> topLeadingClearance.heightDp
                    useTopCenterClearanceForAudio -> topCenterClearance.heightDp
                    else -> worldOverlayTop
                }
                Box(
                    modifier = Modifier.bookLeadingPaneOverlayHost(
                        boxScope = this,
                        bookLeadingPaneWidthDp = leadingPaneWidthDp,
                        bookAlignment = Alignment.TopStart,
                        defaultAlignment = if (useLiquidGlassWideCanopyCap) Alignment.TopCenter else Alignment.TopStart,
                        startOffsetDp = worldOverlayStart,
                        verticalSafeAreaSide = if (parcelAudioTopOffset <= 0.dp) WindowInsetsSides.Top else null,
                        applySafeAreaPadding = true,
                        startEdgeCovered = worldOverlayStart > 0.dp || useStartRail,
                        endEdgeCovered = worldOverlayEnd > 0.dp,
                        onSizeChanged = {
                            parcelAudioOverlayBottomPx = it.height
                            parcelAudioOverlayWidthPx = it.width
                        },
                    )
                        .padding(
                            top = parcelAudioTopOffset,
                            end = if (leadingPaneWidthDp != null) 0.dp else worldOverlayEnd,
                        )
                        .padding(horizontal = audioBarHorizontalMargin)
                        .then(
                            when {
                                useOrbitalWideCanopyCap -> Modifier.widthIn(max = ORBITAL_WIDE_CANOPY_MAX_WIDTH)
                                useLiquidGlassWideCanopyCap -> Modifier.widthIn(max = LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH)
                                else -> Modifier
                            },
                        )
                        .fillMaxWidth(),
                ) {
                    ParcelAudioBar(
                        host = host,
                        floatingOverlay = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { parcelAudioBarWidthPx = it.width },
                    )
                }
            }
        }
        return
    }
    val nonWorldTopPadding = overlayInsets.calculateTopPadding()
    val nonWorldStartPadding = overlayInsets.calculateStartPadding(layoutDirection)
    val nonWorldEndPadding = overlayInsets.calculateEndPadding(layoutDirection)
    val nonWorldBottomPadding = overlayInsets.calculateBottomPadding()
    val remainingNonWorldOverlayInsets = remember(nonWorldEndPadding, nonWorldBottomPadding) {
        PaddingValues(end = nonWorldEndPadding, bottom = nonWorldBottomPadding)
    }
    var nonWorldLeadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
    val nonWorldBookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(
        useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
        leadingOffsetDp = nonWorldLeadingOffsetDp,
    )
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = nonWorldStartPadding, top = nonWorldTopPadding)
            .trackLeadingWindowOffset { if (nonWorldLeadingOffsetDp != it) nonWorldLeadingOffsetDp = it },
    ) {
        if (showParcelAudioBar) {
            val audioBarModifier = (nonWorldBookMaxWidthDp?.let { Modifier.widthIn(max = it) } ?: Modifier)
                .fillMaxWidth()
            ParcelAudioBar(
                host = host,
                modifier = audioBarModifier,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalShellOverlayInsets provides remainingNonWorldOverlayInsets) {
                content()
            }
        }
    }
}

@Composable
internal fun RootDestinationBody(
    host: ViewerHost,
    currentDestination: NavDestination,
    isZen: Boolean,
    canSplit: Boolean,
    splitMode: SplitCockpitMode,
    splitCockpitEnabled: Boolean,
    mountWorldViewport: Boolean,
    pocketModeEnabled: Boolean = false,
    returnDestination: NavDestination?,
    toggleZen: () -> Unit,
    onExpandSplitCockpit: () -> Unit,
    onOpenDockedPane: (SplitCockpitPane) -> Unit = { onExpandSplitCockpit() },
    onSelectDestination: (NavDestination) -> Unit,
    onReturnToDestination: (NavDestination) -> Unit,
    visibleNavDestinations: List<NavDestination>? = null,
    worldViewportExitDestination: NavDestination = visibleNavDestinations?.let { visible ->
        val home = visible.firstOrNull { it != NavDestination.MORE } ?: NavDestination.WORLD
        if (home != NavDestination.WORLD) {
            home
        } else {
            visible.firstOrNull { it != NavDestination.WORLD } ?: NavDestination.MORE
        }
    } ?: resolveWorldViewportExitDestination(),
    destinationBadges: Map<NavDestination, Int> = emptyMap(),
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        if (currentDestination != NavDestination.WORLD && mountWorldViewport) {
            worldViewport(false, false, toggleZen) { onSelectDestination(worldViewportExitDestination) }
        }
        when (currentDestination) {
            NavDestination.CHAT -> {
                ChatScreen(host)
            }

            NavDestination.FRIENDS -> {
                PeopleHubScreen(host)
            }

            NavDestination.RADAR -> {
                RadarScreen(host)
            }

            NavDestination.GROUPS -> {
                GroupsScreen(host)
            }

            NavDestination.MAP -> {
                MapScreen(
                    host = host,
                    onOpenMaturitySettings = {
                        onSelectDestination(NavDestination.MORE)
                    },
                )
            }

            NavDestination.WORLD -> {
                if (pocketModeEnabled) {
                    PocketModeCommuterDeck(
                        host = host,
                        onOpenRadar = { onSelectDestination(NavDestination.RADAR) },
                    )
                } else {
                    val showCollapsedSplitExpand = !isZen && canSplit && !splitCockpitEnabled
                    val isVerticalSplit = splitMode == SplitCockpitMode.TABLETOP ||
                        splitMode == SplitCockpitMode.PORTRAIT_STACKED
                    val density = LocalDensity.current
                    val menuItemVerticalPadding = LocalLinkpointDensity.current.menuItemVerticalPadding
                    val textButtonHorizontalPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding
                    var measuredExpandChipHeightPx by remember { mutableIntStateOf(0) }
                    var measuredExpandChipWidthPx by remember { mutableIntStateOf(0) }
                    if (!showCollapsedSplitExpand || !isVerticalSplit) {
                        measuredExpandChipHeightPx = 0
                    }
                    if (!showCollapsedSplitExpand || isVerticalSplit) {
                        measuredExpandChipWidthPx = 0
                    }
                    val collapsedVerticalExpandClearance = resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
                        isZen = isZen,
                        canSplit = canSplit,
                        splitCockpitEnabled = splitCockpitEnabled,
                        splitMode = splitMode,
                        menuItemVerticalPadding = menuItemVerticalPadding,
                        measuredExpandChipHeight = with(density) { measuredExpandChipHeightPx.toDp() },
                    )
                    val collapsedHorizontalExpandClearance = resolveCollapsedHorizontalSplitExpandHudEndClearanceDp(
                        isZen = isZen,
                        canSplit = canSplit,
                        splitCockpitEnabled = splitCockpitEnabled,
                        splitMode = splitMode,
                        textButtonHorizontalPadding = textButtonHorizontalPadding,
                        measuredExpandChipWidth = with(density) { measuredExpandChipWidthPx.toDp() },
                    )
                    if (mountWorldViewport) {
                        val splitCockpitAvailable = canSplit && !pocketModeEnabled
                        CompositionLocalProvider(
                            LocalWorldHudExtraBottomClearance provides collapsedVerticalExpandClearance,
                            LocalWorldHudExtraEndClearance provides collapsedHorizontalExpandClearance,
                        ) {
                            worldViewport(true, isZen, toggleZen) {
                                if (shouldRouteChatTriggerToDockedCockpit(
                                        currentDestination = currentDestination,
                                        splitCockpitAvailable = splitCockpitAvailable,
                                    )
                                ) {
                                    onOpenDockedPane(SplitCockpitPane.CHAT)
                                } else {
                                    onSelectDestination(worldViewportExitDestination)
                                }
                            }
                        }
                    }
                    if (!isZen && canSplit && !splitCockpitEnabled) {
                        val performUiAudio = rememberUiAudioPerformer()
                        val overlayInsets = LocalShellOverlayInsets.current
                        val layoutDirection = LocalLayoutDirection.current
                        val bottomOverlayInset = overlayInsets.calculateBottomPadding()
                        val endOverlayInset = overlayInsets.calculateEndPadding(layoutDirection)
                        val expandChipModifier = Modifier
                            .align(
                                if (isVerticalSplit) {
                                    Alignment.BottomCenter
                                } else {
                                    Alignment.CenterEnd
                                },
                            )
                            .then(
                                if (isVerticalSplit) {
                                    Modifier
                                        .then(
                                            if (bottomOverlayInset <= 0.dp) {
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(
                                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            top = menuItemVerticalPadding,
                                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            bottom = bottomOverlayInset + menuItemVerticalPadding,
                                        )
                                } else {
                                    Modifier
                                        .then(
                                            if (endOverlayInset <= 0.dp) {
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.End)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(
                                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            top = menuItemVerticalPadding,
                                            end = endOverlayInset + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            bottom = menuItemVerticalPadding,
                                        )
                                },
                            )
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .onSizeChanged { size ->
                                if (isVerticalSplit && measuredExpandChipHeightPx != size.height) {
                                    measuredExpandChipHeightPx = size.height
                                } else if (!isVerticalSplit && measuredExpandChipWidthPx != size.width) {
                                    measuredExpandChipWidthPx = size.width
                                }
                            }
                            .testTag("split_cockpit_expand")
                        ThemedChip(
                            label = stringResource(R.string.shell_root_split_cockpit_label),
                            icon =
                            if (isVerticalSplit) {
                                LinkpointIcons.Nav.ChevronUp
                            } else {
                                LinkpointIcons.Layout.Workspace
                            },
                            onClick = {
                                performUiAudio(UiInteractionSound.DRAWER_OPEN)
                                onExpandSplitCockpit()
                            },
                            playInteractionSound = false,
                            accessibilityLabel =
                            stringResource(
                                if (isVerticalSplit) {
                                    R.string.shell_root_open_bottom_cockpit
                                } else {
                                    R.string.shell_root_open_split_cockpit
                                },
                            ),
                            modifier = expandChipModifier,
                        )
                    }
                }
            }

            NavDestination.INVENTORY -> {
                InventoryScreen(host)
            }

            NavDestination.OUTFITS -> {
                OutfitsAppearanceScreen(host)
            }

            NavDestination.OBJECTS -> {
                AreaSearchWorkspaceHost(host = host, useDefaultPaddingWithoutShellOverlay = false)
            }

            NavDestination.PARCEL -> {
                ParcelAdminScreen(host)
            }

            NavDestination.TRANSACTIONS -> {
                TransactionsScreen(host)
            }

            NavDestination.MUTE_LIST -> {
                BlockedListScreen(host)
            }

            NavDestination.MORE -> {
                MoreScreen(
                    host = host,
                    returnDestination = returnDestination,
                    onReturnToDestination = onReturnToDestination,
                    visibleNavDestinations = visibleNavDestinations,
                    onSelectNavDestination = onSelectDestination,
                    destinationBadges = destinationBadges,
                )
            }
        }
    }
}

// rememberImeVisible and keyboardSafeScaffoldBody live in :viewer-ui-components.

internal fun hasActiveTopOverlayItem(
    host: ViewerHost,
    privacyShield: PrivacyShieldState,
    dismissedRestartId: String?,
    regionRestartState: app.linkpoint.core.model.RegionRestartState? = host.session.regionRestartState.value,
    hasActiveAlertToasts: Boolean = host.activeAlertToasts.value.isNotEmpty(),
    hasActiveQuickReplyToasts: Boolean = host.quickReplyToasts.items.value.isNotEmpty(),
): Boolean {
    val activeRestartBanner = regionRestartState?.takeIf {
        it.notificationId != dismissedRestartId
    }
    val showScreenshotBanner = privacyShield.screenshotNoticeVisible && !privacyShield.isActive
    return hasActiveAlertToasts ||
        hasActiveQuickReplyToasts ||
        showScreenshotBanner ||
        activeRestartBanner != null
}

/**
 * Dismisses the topmost active top-overlay item in deterministic order:
 * 1. Alert toast
 * 2. Quick-reply toast
 * 3. Privacy shield screenshot banner
 * 4. Dismissible region restart banner
 *
 * Returns `true` when an overlay item was dismissed, or `false` when no active overlay existed.
 */
internal fun dismissTopmostOverlayItem(
    host: ViewerHost,
    privacyShield: PrivacyShieldState,
    dismissedRestartId: String?,
    onDismissRestartId: (String) -> Unit,
    regionRestartState: app.linkpoint.core.model.RegionRestartState? = host.session.regionRestartState.value,
): Boolean {
    val topAlert = host.activeAlertToasts.value.firstOrNull()
    if (topAlert != null) {
        host.dismissAlertToast(topAlert.id)
        return true
    }
    val topQuickReply = host.quickReplyToasts.items.value.firstOrNull()
    if (topQuickReply != null) {
        val _ = host.quickReplyToasts.dismiss(topQuickReply.coalesceKey)
        return true
    }
    if (privacyShield.screenshotNoticeVisible && !privacyShield.isActive) {
        host.dismissPrivacyShieldScreenshotNotice()
        return true
    }
    val activeRestartBanner = regionRestartState?.takeIf {
        it.notificationId != dismissedRestartId
    }
    if (activeRestartBanner != null) {
        onDismissRestartId(activeRestartBanner.notificationId)
        host.session.dismissNotification(activeRestartBanner.notificationId)
        return true
    }
    return false
}

/**
 * Shared top-center overlay container that applies safe-area and IME inset padding once,
 * enables vertical scrolling when stacked overlays overflow the safe viewport, and stacks
 * the sticky [RegionRestartCountdownBanner], active alert toasts, quick-reply toasts, and
 * [PrivacyShieldScreenshotBanner] vertically without overlapping.
 */
@Composable
internal fun TopOverlayStack(
    host: ViewerHost,
    privacyShield: PrivacyShieldState,
    modifier: Modifier = Modifier,
    topChromeInsetDp: Dp = 0.dp,
    topLeadingClearance: ShellTopLeadingClearance = ShellTopLeadingClearance.Zero,
    topCenterClearance: ShellTopCenterClearance = ShellTopCenterClearance.Zero,
    maxHeightDp: Dp = Dp.Unspecified,
    dismissedRestartId: String? = null,
    onDismissRestartId: ((String) -> Unit)? = null,
    regionRestartStateOverride: app.linkpoint.core.model.RegionRestartState? = null,
) {
    val collectedRegionRestartState by host.session.regionRestartState.collectAsStateWithLifecycle()
    val regionRestartState = regionRestartStateOverride ?: collectedRegionRestartState
    val activeAlertToasts by host.activeAlertToasts.collectAsStateWithLifecycle()
    val quickReplyItems by host.quickReplyToasts.items.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    var localDismissedRestartId by rememberSaveable { mutableStateOf<String?>(null) }
    val effectiveDismissedRestartId = if (onDismissRestartId != null) {
        dismissedRestartId
    } else {
        localDismissedRestartId
    }
    val markRestartDismissed: (String) -> Unit = { notificationId ->
        if (onDismissRestartId != null) {
            onDismissRestartId(notificationId)
        } else {
            localDismissedRestartId = notificationId
        }
    }
    val activeRestartBanner = regionRestartState?.takeIf { it.notificationId != effectiveDismissedRestartId }
    val showScreenshotBanner = privacyShield.screenshotNoticeVisible && !privacyShield.isActive
    if (
        activeRestartBanner == null &&
        activeAlertToasts.isEmpty() &&
        quickReplyItems.isEmpty() &&
        !showScreenshotBanner
    ) {
        return
    }

    val quickReplySendUnavailableReason = remember(
        host,
        connectionState,
        rlvaEnabled,
        rlvaRestrictions,
    ) {
        { item: app.linkpoint.viewer.QuickReplyToastItem ->
            app.linkpoint.viewer.resolveQuickReplyAvailabilityFailure(
                item = item,
                connectionState = connectionState,
                rlvaEnabled = rlvaEnabled,
                canSendIm = { targetId -> host.session.rlva.canSendIm(targetId) },
            )
        }
    }

    val windowWidthDp = rememberWindowWidthDp()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeAreaInsets = safeAreaChromeInsets()
    val safeStartDp = with(density) {
        (
            if (layoutDirection == LayoutDirection.Rtl) {
                safeAreaInsets.getRight(this, layoutDirection)
            } else {
                safeAreaInsets.getLeft(this, layoutDirection)
            }
            ).toDp()
    }
    val safeEndDp = with(density) {
        (
            if (layoutDirection == LayoutDirection.Rtl) {
                safeAreaInsets.getLeft(this, layoutDirection)
            } else {
                safeAreaInsets.getRight(this, layoutDirection)
            }
            ).toDp()
    }
    val topOverlayMaxWidth = 460.dp
    val intersectsLeadingClearance = topLeadingClearance.isActive &&
        doesCenteredOverlayIntersectLeadingClearance(
            containerWidthDp = windowWidthDp,
            centeredWidthDp = topOverlayMaxWidth,
            occupiedLeadingWidthDp = topLeadingClearance.occupiedWidthDp,
            startPaddingDp = safeStartDp,
            endPaddingDp = safeEndDp,
        )
    val intersectsCenterClearance = topCenterClearance.isActive &&
        doesCenteredOverlayIntersectCenterClearance(
            containerWidthDp = windowWidthDp,
            centeredWidthDp = topOverlayMaxWidth,
            occupiedCenterWidthDp = topCenterClearance.occupiedWidthDp,
            contentStartOffsetDp = topCenterClearance.contentStartOffsetDp,
            startPaddingDp = safeStartDp,
            endPaddingDp = safeEndDp,
        )
    val effectiveTopChromeInsetDp = maxOf(
        topChromeInsetDp,
        if (intersectsLeadingClearance) topLeadingClearance.heightDp else 0.dp,
        if (intersectsCenterClearance) topCenterClearance.heightDp else 0.dp,
    )

    Column(
        modifier = modifier
            .then(
                if (maxHeightDp != Dp.Unspecified && maxHeightDp.isFinite && maxHeightDp > 0.dp) {
                    Modifier.heightIn(max = maxHeightDp)
                } else {
                    Modifier
                },
            )
            .then(
                if (effectiveTopChromeInsetDp > 0.dp) {
                    Modifier
                        .safeAreaChromePadding(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                        .padding(top = effectiveTopChromeInsetDp)
                } else {
                    Modifier.safeAreaChromePadding()
                },
            )
            .imePadding()
            .widthIn(max = topOverlayMaxWidth)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
            .testTag("top_overlay_stack"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (activeRestartBanner != null) {
            RegionRestartCountdownBanner(
                restartState = activeRestartBanner,
                isConnected = connectionState == app.linkpoint.core.model.ConnectionState.CONNECTED,
                onTeleportHome = {
                    if (runConnectedSessionAction(host.session) { host.session.teleportHome() }) {
                        markRestartDismissed(activeRestartBanner.notificationId)
                        host.session.markNotificationRead(activeRestartBanner.notificationId)
                    }
                },
                onStay = {
                    markRestartDismissed(activeRestartBanner.notificationId)
                    host.session.markNotificationRead(activeRestartBanner.notificationId)
                },
                onDismiss = {
                    markRestartDismissed(activeRestartBanner.notificationId)
                    host.session.dismissNotification(activeRestartBanner.notificationId)
                },
            )
        }
        AlertToastHost(
            host = host,
            applyTopInsetPadding = false,
        )
        QuickReplyToastHost(
            controller = host.quickReplyToasts,
            onSend = host::sendQuickReply,
            onOpen = host::openQuickReply,
            sendUnavailableReason = quickReplySendUnavailableReason,
            applyTopInsetPadding = false,
            applyHorizontalPadding = false,
        )
        if (showScreenshotBanner) {
            PrivacyShieldScreenshotBanner(
                onEnablePrivacyShield = { host.setPrivacyShieldManualEnabled(true) },
                onDismiss = host::dismissPrivacyShieldScreenshotNotice,
                applyTopInsetPadding = false,
            )
        }
    }
}

@Composable
internal fun ShellScaffoldFrame(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.background,
    hideBottomBarOnWide: Boolean = true,
    hideBottomBarOnIme: Boolean = true,
    hideTopBarWhenHeaderMerged: Boolean = true,
    consumeStartInsetForRail: Boolean? = null,
    topBar: @Composable () -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    showSnackbarHost: Boolean = true,
    bodyWrapper: @Composable (PaddingValues, @Composable () -> Unit) -> Unit = { pad, body ->
        Box(Modifier.keyboardSafeScaffoldBody(pad)) { body() }
    },
    content: @Composable () -> Unit,
) {
    val imeVisible = rememberEffectiveImeVisible()
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val mergeHeaderIntoRail = hideTopBarWhenHeaderMerged && compactPolicy.mergeHeaderIntoRail
    val shouldConsumeStartInset = consumeStartInsetForRail ?: compactPolicy.useStartRail
    val scaffoldModifier = if (shouldConsumeStartInset) {
        modifier.consumeWindowInsets(safeAreaChromeInsets().only(WindowInsetsSides.Start))
    } else {
        modifier
    }
    val worldSnackbarBottomClearanceState =
        app.linkpoint.viewer.ui.components.LocalWorldSnackbarBottomClearanceState.current
            ?: remember { app.linkpoint.viewer.ui.components.WorldSnackbarBottomClearanceState() }
    CompositionLocalProvider(
        app.linkpoint.viewer.ui.components.LocalWorldSnackbarBottomClearanceState provides worldSnackbarBottomClearanceState,
    ) {
        Scaffold(
            modifier = scaffoldModifier,
            containerColor = containerColor,
            contentWindowInsets = safeAreaChromeInsets(),
            snackbarHost = {
                if (showSnackbarHost) {
                    LinkpointSnackbarHost(
                        hostState = state.snack,
                        windowInsets = WindowInsets.ime
                            .exclude(safeAreaChromeInsets())
                            .only(WindowInsetsSides.Bottom),
                        applyWorldBottomClearance = true,
                    )
                }
            },
            topBar = {
                if (!mergeHeaderIntoRail) {
                    topBar()
                }
            },
            bottomBar = {
                val docReaderState by state.host.documentAudioReader.state.collectAsStateWithLifecycle()
                val showMiniPlayer = docReaderState.isActive && !imeVisible
                val showNavBottomBar = bottomBar != null &&
                    (!hideBottomBarOnWide || !compactPolicy.hideBottomBar) &&
                    (!hideBottomBarOnIme || !imeVisible)
                val showSoftKeyBar = keypadActive && !imeVisible
                if (showMiniPlayer || showNavBottomBar || showSoftKeyBar) {
                    val windowWidthDp = rememberWindowWidthDp()
                    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
                    var bottomChromeLeadingOffsetDp by remember(shouldConsumeStartInset) {
                        mutableStateOf<Dp?>(null)
                    }
                    val fallbackRailWidthDp = if (bookLeadingPaneWidthDp != null && shouldConsumeStartInset) {
                        rememberAdaptiveRailWidth(
                            resolvePackRailBaseWidth(state.packGeometry),
                        ) + resolveShellRuleWidth(state.layout.borderWidth)
                    } else {
                        0.dp
                    }
                    val bookBottomBarMaxWidthDp = if (bookLeadingPaneWidthDp != null) {
                        resolveBookLeadingPaneCanopyMaxWidth(
                            bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                            useStartRail = shouldConsumeStartInset,
                            startRailWidthDp = bottomChromeLeadingOffsetDp ?: fallbackRailWidthDp,
                            horizontalPadding = if (!shouldConsumeStartInset) {
                                bottomChromeLeadingOffsetDp ?: 0.dp
                            } else {
                                0.dp
                            },
                        )
                    } else {
                        null
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .then(
                                if (bookLeadingPaneWidthDp != null) {
                                    Modifier.trackLeadingWindowOffset {
                                        if (bottomChromeLeadingOffsetDp != it) {
                                            bottomChromeLeadingOffsetDp = it
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        if (showMiniPlayer) {
                            DocumentAudioMiniPlayerBar(
                                state = docReaderState,
                                onPlayPause = {
                                    if (docReaderState.isPlaying) {
                                        state.host.documentAudioReader.pause()
                                    } else {
                                        state.host.documentAudioReader.resume()
                                    }
                                },
                                onNextParagraph = { state.host.documentAudioReader.nextParagraph() },
                                onClose = { state.host.documentAudioReader.stop() },
                                bookLeadingPaneWidthDpOverride = bookBottomBarMaxWidthDp,
                                applyBottomSystemBarPadding = !showNavBottomBar && !showSoftKeyBar,
                            )
                        }
                        if (showNavBottomBar) {
                            bottomBar()
                        }
                        if (showSoftKeyBar) {
                            SoftKeyBar(
                                bookLeadingPaneWidthDpOverride = bookBottomBarMaxWidthDp,
                                omitStartSystemBarInset = shouldConsumeStartInset,
                            )
                        }
                    }
                }
            },
        ) { pad ->
            val bottomChromeHeightDp = rememberPreImeBottomChromeHeightDp(
                measuredBottomPaddingDp = pad.calculateBottomPadding(),
                imeVisible = imeVisible,
                state.layout.key,
                state.packGeometry,
                compactPolicy,
                keypadActive,
                bottomBar != null,
                hideBottomBarOnWide,
                hideBottomBarOnIme,
                LocalDensity.current,
            )
            CompositionLocalProvider(LocalShellBottomChromeHeightDp provides bottomChromeHeightDp) {
                bodyWrapper(pad) {
                    ShellCompactMergedHeaderContent(
                        host = state.host,
                        merged = mergeHeaderIntoRail,
                        content = content,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ShellHeaderRow(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    titleText: String = state.title,
    titleContentDescription: String? = null,
    titleSemanticText: String? = null,
    subtitleText: String = state.subtitle,
    titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium,
    titleColor: Color = Color.Unspecified,
    titleFontWeight: FontWeight? = null,
    titleLetterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    titleTextAlign: TextAlign? = null,
    subtitleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelSmall,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    subtitleFontWeight: FontWeight? = null,
    subtitleMaxLines: Int = 1,
    subtitleMaxWidth: Dp = Dp.Unspecified,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingActions: @Composable () -> Unit = { HeaderActionIcons(state) },
    minHeight: Dp = state.packGeometry.toolbarHeightDp.dp,
    collapseToSingleLine: Boolean = rememberShouldCollapseShellHeader(
        rememberShellCompactHeightPolicy(state),
        state,
    ),
    titleTransform: (String) -> String = { it },
    subscreenTitleTransform: (String) -> String = { it },
    showInlineSubtitle: Boolean = true,
) {
    val compactHeight = collapseToSingleLine
    val subscreenHeader = state.subscreenHeader
    val effectiveTitleText = subscreenHeader?.title?.let(subscreenTitleTransform)?.let(titleTransform)
        ?: titleTransform(titleText)
    val effectiveSubtitleText = if (!showInlineSubtitle) {
        ""
    } else if (subscreenHeader != null) {
        subscreenHeader.subtitle.orEmpty()
    } else {
        subtitleText
    }
    val effectiveLeadingContent: (@Composable () -> Unit)? = if (subscreenHeader != null) {
        {
            ThemedIconButton(
                onClick = subscreenHeader.onBack,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(subscreenHeader.backButtonTestTag),
            ) {
                Icon(
                    LinkpointIcons.Nav.Back,
                    subscreenHeader.backContentDescription ?: stringResource(R.string.shell_more_back_cd),
                )
            }
        }
    } else {
        leadingContent
    }
    val effectiveTrailingActions: @Composable () -> Unit = {
        subscreenHeader?.extraActions?.invoke()
        val returnToTabLabel = subscreenHeader?.returnToTabLabel
        val onReturnToTab = subscreenHeader?.onReturnToTab
        if (returnToTabLabel != null && onReturnToTab != null) {
            ThemedChip(
                onClick = onReturnToTab,
                label = { Text(returnToTabLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier
                    .widthIn(max = 176.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("more_return_tab_chip"),
            )
        } else {
            trailingActions()
        }
    }
    val parcelStatus = state.parcelStatus
    val onOpenParcelStatus = state.onOpenParcelStatus
    if (subscreenHeader == null && parcelStatus != null && onOpenParcelStatus != null) {
        val density = LocalDensity.current
        val scaledTitleLineHeightDp = with(density) {
            val lineHeight = titleStyle.lineHeight
            when {
                lineHeight.isSp -> lineHeight.toDp()
                titleStyle.fontSize.isSp -> titleStyle.fontSize.toDp() * 1.25f
                else -> 0.dp
            }
        }
        val compactHeightBounds = resolveCompactScreenHeaderHeightBounds(
            minHeight = minHeight,
            scaledTitleLineHeightDp = scaledTitleLineHeightDp,
            compactMinHeightFloor = SHELL_COMPACT_HEADER_MIN_HEIGHT,
            compactMaxHeightCeiling = SHELL_COMPACT_HEADER_MAX_HEIGHT,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (compactHeight) {
                        modifier.heightIn(
                            min = compactHeightBounds.minHeight,
                            max = compactHeightBounds.maxHeight,
                        )
                    } else {
                        Modifier
                            .heightIn(min = minHeight)
                            .then(modifier)
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            effectiveLeadingContent?.invoke()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clipToBounds()
                    .testTag("shell_header_title_slot"),
            ) {
                TopBarLocationCluster(
                    snapshot = parcelStatus,
                    titleText = effectiveTitleText,
                    fallbackSubtitle = effectiveSubtitleText,
                    onClick = onOpenParcelStatus,
                    titleStyle = titleStyle,
                    titleColor = titleColor,
                    titleFontWeight = titleFontWeight,
                    titleLetterSpacing = titleLetterSpacing,
                    titleTextAlign = titleTextAlign,
                    titleContentDescription = titleContentDescription,
                    titleSemanticText = titleSemanticText,
                    subtitleStyle = subtitleStyle,
                    subtitleColor = subtitleColor,
                    subtitleFontWeight = subtitleFontWeight,
                    subtitleMaxWidth = subtitleMaxWidth,
                    collapseToSingleLine = compactHeight,
                    showInlineSubtitle = showInlineSubtitle,
                )
            }
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.listSpacing))
            effectiveTrailingActions()
        }
    } else {
        ThemedScreenHeader(
            title = effectiveTitleText,
            subtitle = effectiveSubtitleText.ifBlank { null },
            leadingContent = effectiveLeadingContent,
            trailingActions = effectiveTrailingActions,
            contentModifier = modifier,
            titleSlotTestTag = "shell_header_title_slot",
            applyDefaultContentPadding = false,
            minHeight = minHeight,
            collapseToSingleLine = compactHeight,
            compactOnNarrowOrLargeFont = false,
            showContainerBackground = false,
            showDivider = false,
            showHeadDecorators = false,
            titleStyleOverride = titleStyle,
            titleColorOverride = titleColor,
            titleFontWeightOverride = titleFontWeight,
            titleLetterSpacingOverride = titleLetterSpacing,
            titleTextAlign = titleTextAlign,
            titleContentDescription = if (subscreenHeader != null) null else titleContentDescription,
            titleSemanticText = if (subscreenHeader != null) null else titleSemanticText,
            titleTransformOverride = { it },
            subtitleStyleOverride = subtitleStyle,
            subtitleColorOverride = subtitleColor,
            subtitleFontWeightOverride = subtitleFontWeight,
            subtitleMaxLines = subtitleMaxLines,
            subtitleMaxWidth = subtitleMaxWidth,
        )
    }
}

/** Dispatches the active [NavChrome] to its corresponding Linkpoint layout shell. */
@Composable
internal fun LinkpointNavChromeShell(
    navChrome: NavChrome,
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val effectiveNavChrome = resolveEffectiveNavChrome(requested = navChrome, keypadActive = keypadActive)
    val effectiveState = if (keypadActive && state.isWide) state.copy(isWide = false) else state
    if (effectiveState.isDesktopMode) {
        DesktopWorkspaceShell(state = effectiveState, content = content)
        return
    }
    when (effectiveNavChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> LcarsSplitFrameShell(
            state = effectiveState,
            host = effectiveState.host,
            content = content,
        )

        NavChrome.TOP_PIVOT -> MetroPivotShell(state = effectiveState, content = content)

        NavChrome.LEFT_RAIL -> RuleAndRailShell(state = effectiveState, content = content)

        NavChrome.BOTTOM_TERMINAL -> TerminalWireframeShell(state = effectiveState, content = content)

        NavChrome.BOTTOM_EDITORIAL -> PressEditorialShell(state = effectiveState, content = content)

        NavChrome.BOTTOM_DOCK -> PolishedGlassShell(state = effectiveState, content = content)

        NavChrome.ORBITAL_HUD -> OrbitalHudShell(state = effectiveState, content = content)

        NavChrome.COMPACT_DOCK -> CompactDockShell(state = effectiveState, content = content)

        NavChrome.PIP_BOY -> PipBoyConsoleShell(state = effectiveState, content = content)

        NavChrome.STARGATE_COMMAND -> StargateCommandShell(state = effectiveState, content = content)

        NavChrome.LIQUID_GLASS -> LiquidGlassShell(state = effectiveState, content = content)

        NavChrome.M3_EXPRESSIVE -> M3ExpressiveShell(state = effectiveState, content = content)

        NavChrome.WINAMP_CLASSIC -> WinampClassicShell(state = effectiveState, content = content)

        NavChrome.WIN95_CLASSIC -> Win95ClassicShell(state = effectiveState, content = content)

        NavChrome.FRUTIGER_AERO -> FrutigerAeroShell(state = effectiveState, content = content)

        NavChrome.PSP_XMB -> PspXmbShell(state = effectiveState, content = content)

        NavChrome.MAC_AQUA -> MacAquaShell(state = effectiveState, content = content)

        NavChrome.SWISS_GRID -> SwissGridShell(state = effectiveState, content = content)

        NavChrome.BRUTALIST -> BrutalistShell(state = effectiveState, content = content)

        NavChrome.SKEUOMORPH -> SkeuomorphShell(state = effectiveState, content = content)

        NavChrome.CYBERPUNK -> CyberpunkShell(state = effectiveState, content = content)
    }
}
