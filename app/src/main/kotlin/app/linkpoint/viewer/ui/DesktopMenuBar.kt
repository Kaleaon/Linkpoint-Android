package app.linkpoint.viewer.ui

import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.isSwissGridLayout
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import app.linkpoint.viewer.ui.components.DesktopDropdownMenuItemRow
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LcarsPillCap
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.resolveSharpBevelFrameInset
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel

/**
 * 32dp desktop menu bar featuring the 7 `FMENU` dropdowns (`File`, `Edit`, `View`, `World`,
 * `Avatar`, `Build`, `Help`), dynamic 20-floater `View` checkmarks, full WAI-ARIA keyboard traversal,
 * and a trailing telemetry strip (L$ balance, region + maturity, FPS, clock, and theme trigger).
 */
@Composable
internal fun DesktopMenuBar(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isSharpBevel = LookResolver.isSharpBevel(state.layout)
    val sharpBevelInset = resolveSharpBevelFrameInset(
        look = state.look,
        layout = state.layout,
        isSharpBevel = isSharpBevel,
    )
    val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(
        desktopAdaptation = state.look.desktopAdaptation,
        isSharpBevel = isSharpBevel,
        isChamfer = state.layout.look.card == CardStyle.CHAMFER,
        flatOverlayChrome = state.look.flatOverlayChrome,
        chamferMode = state.layout.chamferMode,
        layout = state.layout,
    )
    val isGlossTreatment = state.look.surfaceTreatment == SurfaceTreatment.GLOSS
    val isGloss = isGlossTreatment && glassEnabled
    val isFrosted = state.look.surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedCapsuleChrome = LookResolver.usesFrostedCapsuleFloaterCorners(state.layout)
    val useFrostedGlass = isFrosted && glassEnabled
    val showFullBleedFrostedDivider = usesFullBleedFrostedBarDivider(
        useFrostedGlass = useFrostedGlass,
        useFrostedCapsuleChrome = useFrostedCapsuleChrome,
    )
    val isAquaPorcelain = state.look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val isArtDeco = state.layout.navChrome == NavChrome.LEFT_RAIL
    val isCyberpunk = state.layout.navChrome == NavChrome.CYBERPUNK
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val isPressEditorial = state.layout.navChrome == NavChrome.BOTTOM_EDITORIAL
    val isSwissGrid = isSwissGridLayout(state.layout)
    val showFullBleedSwissDivider = isSwissGrid && !useFrostedCapsuleChrome && !showFullBleedFrostedDivider
    val isOrbitalHud = state.layout.navChrome == NavChrome.ORBITAL_HUD
    val isPipBoy = menuBarChrome.showPipBoyTelemetryRule
    val showLcarsSweep = menuBarChrome.showElbowBar
    val triggerMinHeight = menuBarChrome.height.coerceAtLeast(DESKTOP_MIN_TARGET_SIZE)
    val barContainerColor = resolveDesktopBarContainerColor(
        colorScheme = cs,
        showLcarsSweep = showLcarsSweep,
        isSharpBevel = isSharpBevel,
        isGlossTreatment = isGlossTreatment,
        isAquaPorcelain = isAquaPorcelain,
        useFrostedGlass = useFrostedGlass,
        isPressEditorial = isPressEditorial,
        isMenuBar = true,
    )
    val lcarsSweepColors = if (showLcarsSweep) {
        resolveLcarsDesktopSweepColors(
            colorScheme = cs,
            surfaceBackground = barContainerColor,
            accentBand = menuBarChrome.accentBand,
            highContrast = state.look.highContrast,
        )
    } else {
        null
    }
    val stargateColors = if (isStargateCommand) {
        stargateTacticalColors(
            colorScheme = cs,
            surfaceBackground = barContainerColor,
            highContrast = state.look.highContrast,
        )
    } else {
        null
    }
    val aquaMenuColors = if (isAquaPorcelain) {
        resolveMacAquaMenuBarColors(
            colorScheme = cs,
            policy = MacAquaAccessibilityPolicy.from(state.look, glassEnabled = glassEnabled),
        )
    } else {
        null
    }
    val overlayColor = if (state.look.paletteOverlayEnabled) state.look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (state.look.paletteOverlayEnabled) state.look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (state.look.paletteOverlayEnabled) state.look.paletteOverlayBlendMode else null
    val baseBarColors = resolveDesktopBarForegroundColors(
        surfaceTreatment = state.look.surfaceTreatment,
        barContainerColor = barContainerColor,
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        isLight = lp.isLight,
        glassEnabled = glassEnabled,
        frostedAlpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
        frostedRefractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
        paletteOverlayColor = overlayColor,
        paletteOverlayOpacity = overlayOpacity,
        paletteOverlayBlendMode = overlayBlendMode,
        minTextContrast = state.look.textFloor,
    )
    val barColors = if (aquaMenuColors != null) {
        baseBarColors.copy(
            primaryText = aquaMenuColors.contentColor,
            secondaryText = aquaMenuColors.secondaryContentColor,
            accentText = aquaMenuColors.balanceColor,
        )
    } else {
        baseBarColors
    }
    val chromeRuleWidth = resolveHighContrastShellRuleWidth(
        layoutBorderWidth = state.layout.borderWidth,
        controlBorderWidth = state.look.controlBorderWidth,
    )
    val orbitalAccentBorderColor = if (isOrbitalHud) {
        resolveOrbitalCapsuleBorderColor(cs, highContrast = state.look.highContrast)
    } else {
        null
    }
    val barBorder = when {
        orbitalAccentBorderColor != null ->
            state.look.borderStroke(orbitalAccentBorderColor, width = chromeRuleWidth)

        isGloss || useFrostedGlass || showLcarsSweep || isArtDeco || isCyberpunk || isStargateCommand || isPipBoy || showFullBleedSwissDivider || isPressEditorial ->
            null

        else ->
            resolveDesktopBarBorder(state.look, cs.outlineVariant, isSharpBevel = isSharpBevel)
    }
    val chromeElevation = resolveShellChromeElevation(
        shadowPolicy = state.look.shadowPolicy,
        cardElevation = state.look.chromeShadowElevation,
        surfaceTreatment = state.look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val barShape = if (useFrostedCapsuleChrome) RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS) else RectangleShape
    val barCornerRadius = if (useFrostedCapsuleChrome) DESKTOP_FROSTED_CAPSULE_RADIUS else 0.dp
    val frostedMargin = state.layout.spacingUnit
    val menuBarSurfaceModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = menuBarChrome.height + sharpBevelInset * 2)
        .then(
            when {
                useFrostedGlass ->
                    Modifier
                        .themedLiquidGlass(
                            cornerRadius = barCornerRadius,
                            alpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                            refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                            tintOverride = barContainerColor,
                            rimWidth = chromeRuleWidth,
                            drawRim = useFrostedCapsuleChrome && barBorder == null,
                        )
                        .clip(barShape)
                        .then(if (useFrostedCapsuleChrome) Modifier.consumeDesktopOverlayPointers() else Modifier)

                useFrostedCapsuleChrome -> Modifier.consumeDesktopOverlayPointers()

                isAquaPorcelain -> Modifier.macAquaPinstripe()

                else -> Modifier
            },
        )
        .testTag("desktop_menu_bar")
    val menuBarContentColor = barColors.primaryText
    val menuBarContainerColor = if (isAquaPorcelain || useFrostedGlass) Color.Transparent else barContainerColor
    val menuBarContent: @Composable () -> Unit = {
        FrostedBackdropScope(
            active = useFrostedGlass,
            containerTint = barContainerColor,
            rawContentColor = barColors.primaryText,
            glassAlpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
            refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (useFrostedCapsuleChrome) Modifier else Modifier.safeTopBarPadding()),
                ) {
                    val menuBarVerticalPadding = sharpBevelInset
                    val baseMenuBarHorizontalPadding = if (useFrostedCapsuleChrome) {
                        LocalLinkpointDensity.current.listSpacing
                    } else {
                        LocalLinkpointDensity.current.compactSpacing
                    }
                    val menuBarHorizontalPadding = maxOf(
                        sharpBevelInset,
                        LookResolver.resolveDesktopCapsuleBarHorizontalPadding(
                            layout = state.layout,
                            basePadding = baseMenuBarHorizontalPadding,
                            barHeight = maxOf(menuBarChrome.height, triggerMinHeight) + menuBarVerticalPadding * 2,
                            verticalPadding = menuBarVerticalPadding,
                        ),
                    )
                    val menuBarWidth = (maxWidth - sharpBevelInset * 2).coerceAtLeast(0.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = menuBarChrome.height + menuBarVerticalPadding * 2)
                            .padding(horizontal = menuBarHorizontalPadding, vertical = menuBarVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        if (lcarsSweepColors != null) {
                            val menuCapWidth = (menuBarChrome.elbowWidth * 0.55f)
                                .coerceIn(look.lcars.sectionCapWidth, menuBarChrome.elbowWidth.coerceAtLeast(look.lcars.sectionCapWidth))
                            LcarsPillCap(
                                color = lcarsSweepColors.capColor,
                                width = menuCapWidth,
                                height = look.lcars.compactSweepBarHeight,
                                shape = menuBarChrome.titleCapShape,
                                modifier = Modifier.clearAndSetSemantics {
                                    testTag = "desktop_menu_bar_lcars_pill_cap"
                                },
                            )
                        }
                        if (orbitalAccentBorderColor != null) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(look.badgeShape)
                                    .background(orbitalAccentBorderColor)
                                    .clearAndSetSemantics {
                                        testTag = "desktop_menu_bar_orbital_beacon"
                                    },
                            )
                        }
                        DesktopMenuButtonsRow(
                            desktopChrome = state.desktopChrome,
                            isDesktopFloatersMode = state.splitMode == SplitCockpitMode.DESKTOP_FLOATERS,
                            barContentColor = barColors.primaryText,
                            barExpandedContentColor = barColors.expandedContent,
                            triggerMinHeight = triggerMinHeight,
                            surfaceBackground = barContainerColor,
                            modifier = Modifier.weight(1f),
                        )
                        DesktopMenuTelemetryStrip(
                            state = state,
                            barColors = barColors,
                            surfaceBackground = barContainerColor,
                            menuBarWidth = menuBarWidth,
                        )
                    }
                }
                DesktopBarViewportDividers(
                    state = state,
                    tagPrefix = "desktop_menu_bar",
                    lcarsSweepColors = lcarsSweepColors,
                    lcarsEndCapShape = menuBarChrome.titleCapShape,
                    stargateDividerColor = stargateColors?.divider,
                    isArtDeco = isArtDeco,
                    isCyberpunk = isCyberpunk,
                    isPipBoy = isPipBoy,
                    showFullBleedFrostedDivider = showFullBleedFrostedDivider,
                    showFullBleedSwissDivider = showFullBleedSwissDivider,
                    isPressEditorial = isPressEditorial,
                    useDoubleEditorialRule = true,
                    chromeRuleWidth = chromeRuleWidth,
                    barContainerColor = barContainerColor,
                )
            }
        }
    }
    if (useFrostedCapsuleChrome) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .safeTopBarPadding()
                .padding(start = frostedMargin, end = frostedMargin, top = LocalLinkpointDensity.current.microSpacing, bottom = 2.dp),
        ) {
            ThemedSurface(
                modifier = menuBarSurfaceModifier,
                role = ThemedSurfaceRole.PANEL,
                shape = barShape,
                containerColor = menuBarContainerColor,
                contentColor = menuBarContentColor,
                border = barBorder,
                useDefaultBorder = false,
                tonalElevation = 0.dp,
                shadowElevation = chromeElevation,
                applySurfaceTreatment = false,
                allowNeutralCardFillNormalization = false,
                content = menuBarContent,
            )
        }
    } else {
        ThemedSurface(
            modifier = modifier.then(menuBarSurfaceModifier),
            role = ThemedSurfaceRole.PANEL,
            shape = barShape,
            containerColor = menuBarContainerColor,
            contentColor = menuBarContentColor,
            border = barBorder,
            useDefaultBorder = false,
            allowBorderlessInBrutalist = isPipBoy,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            applySurfaceTreatment = !isAquaPorcelain && !useFrostedGlass,
            allowNeutralCardFillNormalization = false,
            content = menuBarContent,
        )
    }
}

internal fun findHoveredMenuHeaderIndex(
    screenPoint: Offset,
    headerBounds: List<Rect?>,
): Int? = headerBounds.indexOfFirst { rect ->
    rect != null && rect.contains(screenPoint)
}.takeIf { it >= 0 }

/**
 * Reusable interactive 7-menu button strip (`File`, `Edit`, `View`, `World`, `Avatar`, `Build`, `Help`)
 * with 216dp minimum dropdown width, 32dp minimum item height, and WAI-ARIA keyboard navigation.
 * Used by [DesktopMenuBar].
 */
@Composable
internal fun DesktopMenuButtonsRow(
    desktopChrome: DesktopChromeState,
    modifier: Modifier = Modifier,
    isDesktopFloatersMode: Boolean = false,
    barContentColor: Color? = null,
    barExpandedContentColor: Color? = null,
    triggerMinHeight: Dp = DESKTOP_MIN_TARGET_SIZE,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val layout = LocalLinkpointLayout.current
    val inputModeManager = LocalInputModeManager.current
    val performUiAudio = rememberUiAudioPerformer()
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val isBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL
    val menus = DesktopMenuId.entries
    var navState by remember { mutableStateOf(DesktopMenuNavigationState()) }
    var menuBarHasFocus by remember { mutableStateOf(false) }
    var handledActivationNonce by remember { mutableIntStateOf(desktopChrome.menuBarActivationNonce) }
    val headerFocusRequesters = remember(menus.size) { List(menus.size) { FocusRequester() } }
    val headerScreenBounds = remember(menus.size) { MutableList<Rect?>(menus.size) { null } }
    val handleHeaderHover: (Int) -> Unit = { targetIndex ->
        val nextState = DesktopMenuNavigationReducer.onHeaderHover(
            state = navState,
            menuIndex = targetIndex,
            floaters = desktopChrome.floaters,
            canUndo = desktopChrome.canUndoBuild,
            canRedo = desktopChrome.canRedoBuild,
            isConnected = desktopChrome.isConnected,
        )
        if (nextState != navState) {
            navState = nextState
        }
    }
    val currentHandleHeaderHover by rememberUpdatedState(handleHeaderHover)
    LaunchedEffect(desktopChrome.menuBarActivationNonce) {
        val nonce = desktopChrome.menuBarActivationNonce
        if (nonce == handledActivationNonce) return@LaunchedEffect
        handledActivationNonce = nonce
        if (navState.openMenu != null || menuBarHasFocus) {
            navState = DesktopMenuNavigationReducer.closeMenu(navState, restoreFocus = false)
            desktopChrome.onReleaseMenuFocus()
        } else {
            val _ = inputModeManager.requestInputMode(InputMode.Keyboard)
            val target = navState.focusedMenuIndex.coerceIn(0, headerFocusRequesters.lastIndex)
            val _ = runCatching { headerFocusRequesters[target].requestFocus() }
        }
    }
    LaunchedEffect(navState.restoreFocusToMenuIndex) {
        navState.restoreFocusToMenuIndex?.takeIf { it in headerFocusRequesters.indices }?.let { target ->
            val _ = inputModeManager.requestInputMode(InputMode.Keyboard)
            val _ = runCatching { headerFocusRequesters[target].requestFocus() }
            navState = DesktopMenuNavigationReducer.clearFocusRestoration(navState)
        }
    }

    val dispatchAction: (DesktopMenuAction) -> Unit = { action ->
        when (action) {
            is DesktopMenuAction.ToggleFloater -> desktopChrome.onToggleFloater(action.floaterId)
            else -> desktopChrome.onMenuAction(action)
        }
    }
    val dispatchActionWithFocusRelease: (DesktopMenuAction, Boolean) -> Unit = { action, releaseFocus ->
        dispatchAction(action)
        if (releaseFocus) {
            when (
                resolveMenuFocusHandoff(
                    action = action,
                    floaters = desktopChrome.floaters,
                    isDesktopFloatersMode = isDesktopFloatersMode,
                )
            ) {
                DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT -> desktopChrome.onReleaseMenuFocus()
                DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER -> desktopChrome.onFocusTopFloater()
                DesktopMenuFocusHandoff.NONE -> Unit
            }
        }
    }

    val menuScrollState = rememberScrollState()
    val canScrollBackward by remember(menuScrollState) {
        derivedStateOf { menuScrollState.canScrollBackward }
    }
    val canScrollForward by remember(menuScrollState) {
        derivedStateOf { menuScrollState.canScrollForward }
    }
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val glassEnabled = LocalGlassEffectsEnabled.current
    val useFlatWireframeOverflowChrome = look.usesFlatWireframeOverflowChrome()
    val skipEdgeFadeMask = useFlatWireframeOverflowChrome || look.usesRetroBevelChrome() || look.usesSkeuomorphTactileBevel()
    val overflowRuleWidth = resolveShellRuleWidth(look.controlBorderWidth)
    val overflowChevronTint = resolveAdaptiveNavOverflowChevronTint(
        colorScheme = cs,
        look = look,
        surfaceTreatment = look.surfaceTreatment,
        fadeColor = surfaceBackground,
        glassEnabled = glassEnabled,
    )

    Box(
        modifier = modifier
            .desktopDockFlatOverflowEdgeDividers(
                showStart = canScrollBackward,
                showEnd = canScrollForward,
                enabled = useFlatWireframeOverflowChrome,
                dividerColor = resolveFlatWireframeOverflowDividerColor(look, cs, surfaceBackground),
                dividerWidth = overflowRuleWidth,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .desktopDockEdgeFadeMask(
                    showStart = canScrollBackward,
                    showEnd = canScrollForward,
                    useFlatWireframeChrome = skipEdgeFadeMask,
                )
                .horizontalScroll(menuScrollState)
                .desktopHorizontalWheelScroll(menuScrollState)
                .onFocusChanged { menuBarHasFocus = it.hasFocus }
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val result = dispatchDesktopMenuNavigationKeyDown(
                        state = navState,
                        keyEvent = keyEvent,
                        desktopChrome = desktopChrome,
                        isRtl = isRtl,
                    )
                    if (result.consumed) {
                        val prevFocused = navState.focusedMenuIndex
                        navState = result.state
                        val action = result.invokedAction
                        if (action != null) {
                            resolveDesktopMenuActionSound(
                                action = action,
                                floaters = desktopChrome.floaters,
                                isDesktopFloatersMode = isDesktopFloatersMode,
                            )?.let(performUiAudio)
                            dispatchActionWithFocusRelease(action, result.releaseFocus)
                        } else {
                            if (result.releaseFocus) {
                                desktopChrome.onReleaseMenuFocus()
                            } else if (navState.openMenu == null && navState.focusedMenuIndex != prevFocused) {
                                val _ = runCatching { headerFocusRequesters[navState.focusedMenuIndex].requestFocus() }
                            }
                            result.sound?.let(performUiAudio)
                        }
                        true
                    } else {
                        false
                    }
                }
                .testTag("desktop_menu_buttons_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((density.listSpacing / 4).coerceAtLeast(2.dp)),
        ) {
            menus.forEachIndexed { index, menuId ->
                val isOpen = navState.openMenu == menuId
                val isFocusedHeader = navState.focusedMenuIndex == index
                Box(
                    contentAlignment = Alignment.Center,
                ) {
                    val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(
                        desktopAdaptation = look.desktopAdaptation,
                        isSharpBevel = isSharpBevel,
                        isChamfer = look.look.card == CardStyle.CHAMFER,
                        flatOverlayChrome = look.flatOverlayChrome,
                        chamferMode = look.chamferMode,
                    )
                    val controlShape = menuBarChrome.controlShape
                    val triggerLabelStyle = MaterialTheme.typography.labelMedium.copy(
                        fontSize = metadataFontSize(menuBarChrome.fontSize),
                        letterSpacing = menuBarChrome.letterSpacingEm.em,
                    )
                    val triggerVerticalPadding = if (triggerMinHeight < 28.dp) 2.dp else 4.dp
                    DesktopMenuBarTrigger(
                        label = stringResource(menuId.labelRes),
                        expanded = isOpen,
                        emphasized = isOpen || isFocusedHeader,
                        minHeight = triggerMinHeight,
                        shape = controlShape,
                        textTransform = menuBarChrome.textTransform,
                        labelStyle = triggerLabelStyle,
                        containerColor = when {
                            isBevel && isOpen -> cs.surfaceContainerHigh
                            isBevel -> cs.surface
                            isOpen -> cs.primaryContainer
                            else -> Color.Transparent
                        },
                        contentColor = when {
                            isBevel -> cs.onSurface
                            isOpen -> barExpandedContentColor ?: cs.onPrimaryContainer
                            else -> barContentColor ?: cs.onSurface
                        },
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = triggerVerticalPadding),
                        focusRequester = headerFocusRequesters[index],
                        onFocused = {
                            if (navState.openMenu == null && navState.focusedMenuIndex != index) {
                                navState = navState.copy(focusedMenuIndex = index)
                            }
                        },
                        onHovered = { handleHeaderHover(index) },
                        onClick = {
                            navState = if (isOpen) {
                                DesktopMenuNavigationReducer.closeMenu(navState, restoreFocus = true)
                            } else {
                                DesktopMenuNavigationReducer.openMenu(
                                    menuIndex = index,
                                    floaters = desktopChrome.floaters,
                                    canUndo = desktopChrome.canUndoBuild,
                                    canRedo = desktopChrome.canRedoBuild,
                                    isConnected = desktopChrome.isConnected,
                                )
                            }
                        },
                        modifier = Modifier
                            .onGloballyPositioned { coordinates ->
                                if (coordinates.isAttached) {
                                    val topLeft = coordinates.localToScreen(Offset.Zero)
                                    val bottomRight = coordinates.localToScreen(
                                        Offset(
                                            x = coordinates.size.width.toFloat(),
                                            y = coordinates.size.height.toFloat(),
                                        ),
                                    )
                                    headerScreenBounds[index] = Rect(topLeft, bottomRight)
                                }
                            }
                            .linkpointBringIntoViewOnFocus()
                            .testTag("desktop_menu_header_${menuId.testTagKey}"),
                    )

                    val items = remember(
                        menuId,
                        desktopChrome.floaters,
                        desktopChrome.canUndoBuild,
                        desktopChrome.canRedoBuild,
                        desktopChrome.isConnected,
                    ) {
                        buildDesktopMenuItems(
                            menuId = menuId,
                            floaters = desktopChrome.floaters,
                            canUndo = desktopChrome.canUndoBuild,
                            canRedo = desktopChrome.canRedoBuild,
                            isConnected = desktopChrome.isConnected,
                        )
                    }
                    var dropdownCoordinates by remember(menuId) { mutableStateOf<LayoutCoordinates?>(null) }
                    ThemedDropdownMenu(
                        expanded = isOpen,
                        onDismissRequest = {
                            if (navState.openMenu != menuId) return@ThemedDropdownMenu
                            navState = DesktopMenuNavigationReducer.closeMenu(navState, restoreFocus = false)
                            desktopChrome.onReleaseMenuFocus()
                        },
                        shape = menuBarChrome.dropdownShape,
                        containerColor = when {
                            isSharpBevel -> cs.surface
                            look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> look.panelSurface.copy(alpha = 1f)
                            else -> look.panelSurface
                        },
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .widthIn(min = DESKTOP_DROPDOWN_MIN_WIDTH)
                            .onGloballyPositioned { coordinates ->
                                dropdownCoordinates = coordinates
                            }
                            .pointerInput(isOpen, menuId) {
                                if (!isOpen) return@pointerInput
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (
                                            event.type == PointerEventType.Move ||
                                            event.type == PointerEventType.Enter ||
                                            event.type == PointerEventType.Exit
                                        ) {
                                            val coords = dropdownCoordinates?.takeIf { it.isAttached } ?: continue
                                            for (change in event.changes) {
                                                val screenPoint = coords.localToScreen(change.position)
                                                findHoveredMenuHeaderIndex(
                                                    screenPoint = screenPoint,
                                                    headerBounds = headerScreenBounds,
                                                )?.let { hoveredIndex ->
                                                    currentHandleHeaderHover(hoveredIndex)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            .then(
                                if (look.flatOverlayChrome) {
                                    Modifier
                                } else {
                                    Modifier.desktopShadow(
                                        spec = menuBarChrome.dropdownShadow,
                                        shape = menuBarChrome.dropdownShape,
                                    )
                                },
                            )
                            .onPreviewKeyEvent { keyEvent ->
                                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                if (keyEvent.consumeUnmodifiedF10KeyDown {
                                        navState = DesktopMenuNavigationReducer.closeMenu(navState, restoreFocus = false)
                                        performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                                        desktopChrome.onReleaseMenuFocus()
                                    }
                                ) {
                                    return@onPreviewKeyEvent true
                                }
                                val result = dispatchDesktopMenuNavigationKeyDown(
                                    state = navState,
                                    keyEvent = keyEvent,
                                    desktopChrome = desktopChrome,
                                    isRtl = isRtl,
                                )
                                if (result.consumed) {
                                    navState = result.state
                                    val action = result.invokedAction
                                    if (action != null) {
                                        resolveDesktopMenuActionSound(
                                            action = action,
                                            floaters = desktopChrome.floaters,
                                            isDesktopFloatersMode = isDesktopFloatersMode,
                                        )?.let(performUiAudio)
                                        dispatchActionWithFocusRelease(action, result.releaseFocus)
                                    } else {
                                        if (result.releaseFocus) {
                                            desktopChrome.onReleaseMenuFocus()
                                        }
                                        result.sound?.let(performUiAudio)
                                    }
                                    true
                                } else {
                                    val forwarded = desktopChrome.onPreviewShortcutKeyEvent
                                    if (forwarded != null) {
                                        if (forwarded(keyEvent)) {
                                            navState = DesktopMenuNavigationReducer.closeMenu(
                                                navState,
                                                restoreFocus = false,
                                            )
                                            true
                                        } else {
                                            false
                                        }
                                    } else {
                                        val shortcut = resolveDesktopChromeFallbackShortcutAction(
                                            desktopChrome = desktopChrome,
                                            key = keyEvent.key,
                                            type = keyEvent.type,
                                            isCtrlPressed = keyEvent.isCtrlPressed,
                                            isShiftPressed = keyEvent.isShiftPressed,
                                            isAltPressed = keyEvent.isAltPressed,
                                            isMetaPressed = keyEvent.isMetaPressed,
                                        )
                                        if (shortcut != null) {
                                            navState = DesktopMenuNavigationReducer.closeMenu(
                                                navState,
                                                restoreFocus = false,
                                            )
                                            resolveDesktopMenuActionSound(
                                                action = shortcut,
                                                floaters = desktopChrome.floaters,
                                                isDesktopFloatersMode = isDesktopFloatersMode,
                                            )?.let(performUiAudio)
                                            dispatchAction(shortcut)
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                }
                            }
                            .testTag("desktop_menu_dropdown_${menuId.testTagKey}"),
                    ) {
                        val popupRootView = LocalView.current.rootView
                        DisposableEffect(isOpen, popupRootView) {
                            if (!isOpen) {
                                onDispose {}
                            } else {
                                val locationOnScreen = IntArray(2)
                                popupRootView.setOnHoverListener { view, motionEvent ->
                                    val action = motionEvent.actionMasked
                                    if (
                                        action == MotionEvent.ACTION_HOVER_ENTER ||
                                        action == MotionEvent.ACTION_HOVER_MOVE
                                    ) {
                                        view.getLocationOnScreen(locationOnScreen)
                                        val screenPoint = Offset(
                                            x = locationOnScreen[0].toFloat() + motionEvent.x,
                                            y = locationOnScreen[1].toFloat() + motionEvent.y,
                                        )
                                        findHoveredMenuHeaderIndex(
                                            screenPoint = screenPoint,
                                            headerBounds = headerScreenBounds,
                                        )?.let { hoveredIndex ->
                                            currentHandleHeaderHover(hoveredIndex)
                                        }
                                    }
                                    false
                                }
                                onDispose {
                                    popupRootView.setOnHoverListener(null)
                                }
                            }
                        }
                        val itemFocusRequesters = remember(items.size) { List(items.size) { FocusRequester() } }
                        LaunchedEffect(isOpen, navState.activeItemIndex, items.size) {
                            val targetIdx = navState.activeItemIndex
                            if (isOpen && targetIdx in itemFocusRequesters.indices && items[targetIdx].isInteractive) {
                                val _ = runCatching { itemFocusRequesters[targetIdx].requestFocus() }
                            }
                        }
                        items.forEachIndexed { itemIdx, item ->
                            if (item.isSeparator) {
                                ThemedHorizontalDivider(
                                    modifier = Modifier
                                        .padding(vertical = 2.dp)
                                        .testTag("desktop_menu_separator_${item.id}"),
                                )
                            } else {
                                val isActive = navState.activeItemIndex == itemIdx
                                val itemSound = resolveDesktopDropdownItemSound(
                                    action = item.action,
                                    isDesktopFloatersMode = isDesktopFloatersMode,
                                )
                                val itemToggleSound = resolveDesktopMenuItemToggleSound(
                                    action = item.action,
                                    isDesktopFloatersMode = isDesktopFloatersMode,
                                )
                                DesktopDropdownMenuItemRow(
                                    id = item.id,
                                    label = item.labelRes?.let { stringResource(it) }.orEmpty(),
                                    shortcutLabel = item.shortcutLabel,
                                    checked = item.checked,
                                    isActive = isActive,
                                    enabled = item.isInteractive,
                                    minHeight = DESKTOP_DROPDOWN_ITEM_MIN_HEIGHT,
                                    focusRequester = itemFocusRequesters[itemIdx],
                                    onFocused = {
                                        if (navState.activeItemIndex != itemIdx) {
                                            navState = navState.copy(activeItemIndex = itemIdx)
                                        }
                                    },
                                    onHovered = {
                                        val nextState = DesktopMenuNavigationReducer.onItemHover(
                                            state = navState,
                                            itemIndex = itemIdx,
                                            items = items,
                                        )
                                        if (nextState != navState) {
                                            navState = nextState
                                        }
                                    },
                                    onClick = {
                                        navState = DesktopMenuNavigationReducer.closeMenu(
                                            navState,
                                            restoreFocus = false,
                                        )
                                        val action = item.action
                                        if (action != null) {
                                            dispatchActionWithFocusRelease(action, true)
                                        } else {
                                            desktopChrome.onReleaseMenuFocus()
                                        }
                                    },
                                    shape = menuBarChrome.dropdownShape,
                                    sound = itemSound,
                                    toggleSound = itemToggleSound,
                                    modifier = Modifier.testTag("desktop_menu_item_${item.id}"),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (canScrollBackward || canScrollForward) {
            Box(modifier = Modifier.matchParentSize()) {
                if (canScrollBackward) {
                    DesktopOverflowChevronButton(
                        isStart = true,
                        isRtl = isRtl,
                        scrollState = menuScrollState,
                        tint = overflowChevronTint,
                        useFlatWireframeOverflowChrome = useFlatWireframeOverflowChrome,
                        ruleWidth = overflowRuleWidth,
                        surfaceBackground = surfaceBackground,
                        testTag = "desktop_menu_overflow_start",
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .fillMaxHeight(),
                    )
                }
                if (canScrollForward) {
                    DesktopOverflowChevronButton(
                        isStart = false,
                        isRtl = isRtl,
                        scrollState = menuScrollState,
                        tint = overflowChevronTint,
                        useFlatWireframeOverflowChrome = useFlatWireframeOverflowChrome,
                        ruleWidth = overflowRuleWidth,
                        surfaceBackground = surfaceBackground,
                        testTag = "desktop_menu_overflow_end",
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

private fun dispatchDesktopMenuNavigationKeyDown(
    state: DesktopMenuNavigationState,
    keyEvent: KeyEvent,
    desktopChrome: DesktopChromeState,
    isRtl: Boolean,
): DesktopMenuKeyResult = DesktopMenuNavigationReducer.onKeyDown(
    state = state,
    key = keyEvent.key,
    floaters = desktopChrome.floaters,
    canUndo = desktopChrome.canUndoBuild,
    canRedo = desktopChrome.canRedoBuild,
    isConnected = desktopChrome.isConnected,
    isRtl = isRtl,
    isCtrlPressed = keyEvent.isCtrlPressed,
    isAltPressed = keyEvent.isAltPressed,
    isMetaPressed = keyEvent.isMetaPressed,
    isShiftPressed = keyEvent.isShiftPressed,
)
