package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopDockAlignment
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.isSwissGridLayout
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.DesktopTaskbarToggleButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarWindowPill
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LcarsPillCap
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.resolveSharpBevelFrameInset
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome

/**
 * 40dp bottom desktop taskbar containing:
 * 1. Inline `Nearby Chat...` form (260dp–340dp wide, 26dp input height, `SAY` submit button)
 * 2. Clickable floater window pills (active, unfocused, minimized states)
 * 3. `CAM HUD` toggle
 * 4. 8 default dock buttons (`fly`, `sit`, `snap`, `mini`, `inv`, `home`, `ao`, `sun`)
 *
 * Uses [Modifier.safeBottomBarOrImePadding] so controls clear navigation bars, display cutouts,
 * and an open on-screen IME without double-stacking bottom padding while keeping the bar surface
 * full-bleed.
 */
@Composable
internal fun DesktopTaskbar(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    applyBottomInsets: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val desktop = state.desktopChrome
    val focusManager = LocalFocusManager.current
    val chatController = rememberDesktopTaskbarChatController(state)

    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val compactGap = (density.listSpacing / 2).coerceAtLeast(2.dp)
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isSharpBevel = LookResolver.isSharpBevel(state.layout)
    val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(
        desktopAdaptation = state.look.desktopAdaptation,
        isSharpBevel = isSharpBevel,
        isChamfer = state.layout.look.card == CardStyle.CHAMFER,
        chamferMode = state.layout.chamferMode,
        layout = state.layout,
    )
    val dockHorizontalArrangement = when (taskbarChrome.dockAlignment) {
        DesktopDockAlignment.LEFT -> Arrangement.spacedBy(compactGap, Alignment.Start)
        DesktopDockAlignment.CENTER -> Arrangement.spacedBy(compactGap, Alignment.CenterHorizontally)
        DesktopDockAlignment.RIGHT -> Arrangement.spacedBy(compactGap, Alignment.End)
    }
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
    val useMacAquaFloatingDock = state.look.usesMacAquaFloatingDock
    val isFloatingDock = useMacAquaFloatingDock || useFrostedCapsuleChrome
    val isFrutigerAero = state.layout.navChrome == NavChrome.FRUTIGER_AERO
    val isWin95Classic = state.layout.navChrome == NavChrome.WIN95_CLASSIC
    val isArtDeco = state.layout.navChrome == NavChrome.LEFT_RAIL
    val isCyberpunk = state.layout.navChrome == NavChrome.CYBERPUNK
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val isPressEditorial = state.layout.navChrome == NavChrome.BOTTOM_EDITORIAL
    val isSwissGrid = isSwissGridLayout(state.layout)
    val showFullBleedSwissDivider = isSwissGrid && !isFloatingDock && !showFullBleedFrostedDivider
    val isOrbitalHud = state.layout.navChrome == NavChrome.ORBITAL_HUD
    val showLcarsSweep = taskbarChrome.showElbowBar
    val lcarsLeadingCapWidth = if (showLcarsSweep && leadingContent == null && !isFrutigerAero && !isWin95Classic) {
        (taskbarChrome.elbowWidth * 0.67f)
            .coerceIn(look.lcars.sectionCapWidth, taskbarChrome.elbowWidth.coerceAtLeast(look.lcars.sectionCapWidth))
    } else {
        0.dp
    }
    val taskbarMinHeight = maxOf(DESKTOP_MIN_TARGET_SIZE, taskbarChrome.height)
    val sharpBevelInset = resolveSharpBevelFrameInset(
        look = state.look,
        layout = state.layout,
        isSharpBevel = isSharpBevel,
    )
    val barContainerColor = resolveDesktopBarContainerColor(
        colorScheme = cs,
        showLcarsSweep = showLcarsSweep,
        isSharpBevel = isSharpBevel,
        isGlossTreatment = isGlossTreatment,
        isAquaPorcelain = isAquaPorcelain,
        useFrostedGlass = useFrostedGlass,
        isPressEditorial = isPressEditorial,
        isMenuBar = false,
    )
    val lcarsSweepColors = if (showLcarsSweep) {
        resolveLcarsDesktopSweepColors(
            colorScheme = cs,
            surfaceBackground = barContainerColor,
            accentBand = taskbarChrome.accentBand,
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
    val overlayColor = if (state.look.paletteOverlayEnabled) state.look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (state.look.paletteOverlayEnabled) state.look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (state.look.paletteOverlayEnabled) state.look.paletteOverlayBlendMode else null
    val barColors = resolveDesktopBarForegroundColors(
        surfaceTreatment = state.look.surfaceTreatment,
        barContainerColor = barContainerColor,
        colorScheme = cs,
        specularHighlight = lp.specularHighlight,
        isLight = lp.isLight,
        glassEnabled = glassEnabled,
        frostedAlpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
        frostedRefractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
        paletteOverlayColor = overlayColor,
        paletteOverlayOpacity = overlayOpacity,
        paletteOverlayBlendMode = overlayBlendMode,
        minTextContrast = state.look.textFloor,
    )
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

        isGloss || useFrostedGlass || showLcarsSweep || isArtDeco || isCyberpunk || isStargateCommand || showFullBleedSwissDivider || isPressEditorial ->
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
    val dockShape = when {
        useFrostedCapsuleChrome -> RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS)
        useMacAquaFloatingDock -> RoundedCornerShape(state.layout.cornerLarge)
        else -> RectangleShape
    }
    val dockCornerRadius = if (useFrostedCapsuleChrome) DESKTOP_FROSTED_CAPSULE_RADIUS else 0.dp
    val floatingDockHorizontalMargin = state.layout.spacingUnit
    val floatingDockBottomMargin = (state.layout.spacingUnit * 0.67f).coerceAtLeast(6.dp)
    val outerDockModifier = if (isFloatingDock) {
        modifier
            .fillMaxWidth()
            .then(if (applyBottomInsets) Modifier.safeBottomBarOrImePadding() else Modifier)
            .padding(
                start = floatingDockHorizontalMargin,
                end = floatingDockHorizontalMargin,
                top = 2.dp,
                bottom = floatingDockBottomMargin,
            )
    } else {
        modifier.fillMaxWidth()
    }
    val innerContentModifier = if (isFloatingDock) {
        Modifier.fillMaxWidth()
    } else {
        Modifier
            .fillMaxWidth()
            .safeBottomBarOrImePadding()
    }
    val taskbarShadowElevation = when {
        useMacAquaFloatingDock -> state.look.chromeShadowElevation
        useFrostedCapsuleChrome -> chromeElevation
        else -> 0.dp
    }
    val controlShape = when {
        useFrostedCapsuleChrome -> RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS)
        useMacAquaFloatingDock -> LookResolver.buttonShapeFor(state.layout)
        else -> taskbarChrome.buttonShape
    }
    val quickChatShape = when {
        useFrostedCapsuleChrome -> RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS)
        useMacAquaFloatingDock -> LookResolver.buttonShapeFor(state.layout)
        else -> taskbarChrome.quickChatShape
    }
    val porcelainOwnsFill = !useFrostedGlass &&
        !useFrostedCapsuleChrome &&
        isAquaPorcelain &&
        barContainerColor != Color.Transparent
    val taskbarSurfaceModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = taskbarMinHeight + sharpBevelInset * 2)
        .then(
            if (porcelainOwnsFill && taskbarShadowElevation > 0.dp) {
                Modifier.shadow(elevation = taskbarShadowElevation, shape = dockShape, clip = false)
            } else {
                Modifier
            },
        )
        .then(
            when {
                useFrostedGlass ->
                    Modifier
                        .themedLiquidGlass(
                            cornerRadius = dockCornerRadius,
                            alpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                            refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                            tintOverride = barContainerColor,
                            rimWidth = chromeRuleWidth,
                            drawRim = useFrostedCapsuleChrome && barBorder == null,
                        )
                        .clip(dockShape)
                        .then(if (useFrostedCapsuleChrome) Modifier.consumeDesktopOverlayPointers() else Modifier)

                useFrostedCapsuleChrome -> Modifier.consumeDesktopOverlayPointers()

                isAquaPorcelain -> Modifier.macAquaPorcelainSurface(
                    cornerRadius = state.layout.cornerLarge,
                    containerColor = barContainerColor,
                    paintBaseFill = porcelainOwnsFill,
                )

                else -> Modifier
            },
        )
        .testTag("desktop_taskbar")

    DesktopTaskbarFrame(
        isFloatingDock = isFloatingDock,
        dockShape = dockShape,
        containerColor = if (useFrostedGlass || porcelainOwnsFill) Color.Transparent else barContainerColor,
        contentColor = barColors.primaryText,
        border = barBorder,
        shadowElevation = if (porcelainOwnsFill) 0.dp else taskbarShadowElevation,
        applySurfaceTreatment = !isFloatingDock && !useFrostedGlass && !porcelainOwnsFill,
        modifier = outerDockModifier,
        surfaceModifier = taskbarSurfaceModifier,
        backdropColor = if (porcelainOwnsFill) barContainerColor else null,
    ) {
        FrostedBackdropScope(
            active = useFrostedGlass,
            containerTint = barContainerColor,
            rawContentColor = barColors.primaryText,
            glassAlpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
            refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(modifier = Modifier.fillMaxWidth()) {
                DesktopBarViewportDividers(
                    state = state,
                    tagPrefix = "desktop_taskbar",
                    lcarsSweepColors = lcarsSweepColors,
                    lcarsEndCapShape = taskbarChrome.titleCapShape,
                    stargateDividerColor = stargateColors?.divider,
                    isArtDeco = isArtDeco,
                    isCyberpunk = isCyberpunk,
                    showFullBleedFrostedDivider = showFullBleedFrostedDivider,
                    showFullBleedSwissDivider = showFullBleedSwissDivider,
                    isPressEditorial = isPressEditorial,
                    useDoubleEditorialRule = false,
                    chromeRuleWidth = chromeRuleWidth,
                    barContainerColor = barContainerColor,
                )
                BoxWithConstraints(
                    modifier = innerContentModifier,
                ) {
                    DesktopTaskbarChatAnnouncements(chatController)
                    val fontScale = currentEffectiveFontScale()
                    val taskbarVerticalPadding = maxOf(2.dp, sharpBevelInset)
                    val baseTaskbarHorizontalPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding
                    val resolvedTaskbarHeight = maxOf(
                        taskbarMinHeight + sharpBevelInset * 2,
                        DESKTOP_MIN_TARGET_SIZE + taskbarVerticalPadding * 2,
                    )
                    val taskbarHorizontalPadding = maxOf(
                        sharpBevelInset,
                        LookResolver.resolveDesktopCapsuleBarHorizontalPadding(
                            layout = state.layout,
                            basePadding = baseTaskbarHorizontalPadding,
                            barHeight = resolvedTaskbarHeight,
                            verticalPadding = taskbarVerticalPadding,
                        ),
                    )
                    val extraCapsuleHorizontalInset = (taskbarHorizontalPadding - baseTaskbarHorizontalPadding).coerceAtLeast(0.dp) * 2
                    val leadingControlReserve = resolveDesktopTaskbarLeadingControlReserve(
                        hasCustomLeadingContent = leadingContent != null,
                        isFrutigerAero = isFrutigerAero,
                        isWin95Classic = isWin95Classic,
                        fontScale = fontScale,
                        itemSpacing = density.listSpacing,
                        lcarsLeadingCapWidth = lcarsLeadingCapWidth,
                        hasWin95StartBadge = state.badgeCount(NavDestination.MORE) > 0,
                    )
                    val widthCaps = resolveDesktopTaskbarWidthCaps(
                        taskbarWidth = maxWidth,
                        fontScale = fontScale,
                        extraHorizontalInset = extraCapsuleHorizontalInset,
                        leadingControlReserve = leadingControlReserve,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = taskbarMinHeight + sharpBevelInset * 2)
                            // ui-audio-quiet: Escape returns keyboard focus to the 3D world viewport
                            .onKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyDown &&
                                    keyEvent.key == Key.Escape &&
                                    !keyEvent.isCtrlPressed &&
                                    !keyEvent.isShiftPressed &&
                                    !keyEvent.isAltPressed
                                ) {
                                    focusManager.clearFocus(force = true)
                                    desktop.onReturnFocusToViewport()
                                    true
                                } else {
                                    false
                                }
                            }
                            .padding(horizontal = taskbarHorizontalPadding, vertical = taskbarVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        // Optional leading slot, Frutiger Aero Start orb, or Win95 Start button when Win95 Classic chrome is active
                        if (leadingContent != null) {
                            leadingContent()
                        } else if (isFrutigerAero) {
                            FrutigerAeroStartOrb(
                                selected = state.isWideDestinationActive(NavDestination.MORE),
                                glassEnabled = isGloss,
                                rimWidth = chromeRuleWidth,
                                onClick = { state.onSelectDestination(NavDestination.MORE) },
                                size = DESKTOP_MIN_TARGET_SIZE,
                                badgeCount = state.badgeCount(NavDestination.MORE),
                                highContrast = state.look.highContrast,
                                minRimRatio = state.look.chromeFloor,
                            )
                        } else if (isWin95Classic) {
                            val startSelected = if (state.isWide) state.isWideDestinationActive(NavDestination.MORE) else state.navLayout.compactSelectionFor(state.selectedDestination) == NavDestination.MORE
                            val startInteractionSource = remember { MutableInteractionSource() }
                            val startBevelPolarity = rememberRetroBevelPolarity(
                                look = state.look,
                                interactionSource = startInteractionSource,
                                selectedOrChecked = startSelected,
                            )
                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(RectangleShape)
                                    .background(contentCs.surface)
                                    .shellTabFocusRing(startInteractionSource, RectangleShape)
                                    .retroBevelChrome(state.look, startBevelPolarity)
                                    .semantics { selected = startSelected }
                                    .themedInteractiveState(
                                        interactionSource = startInteractionSource,
                                        enabled = true,
                                        shape = RectangleShape,
                                        pointerIcon = PointerIcon.Hand,
                                        drawBorder = false,
                                    )
                                    .audioClickable(
                                        interactionSource = startInteractionSource,
                                        indication = ripple(),
                                        role = Role.Button,
                                        sound = null,
                                        onClick = { state.onSelectDestination(NavDestination.MORE) },
                                    )
                                    .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                                    .testTag("win95_start_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.hudChipIconGap),
                            ) {
                                Icon(LinkpointIcons.Nav.TilesGrid, null, Modifier.size(14.dp), tint = contentCs.primary)
                                Text(
                                    text = stringResource(R.string.shell_classic_start),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                ShellTabBadge(count = state.badgeCount(NavDestination.MORE), destination = NavDestination.MORE, active = startSelected)
                            }
                        } else if (lcarsSweepColors != null && lcarsLeadingCapWidth > 0.dp) {
                            LcarsPillCap(
                                color = lcarsSweepColors.capColor,
                                width = lcarsLeadingCapWidth,
                                height = look.lcars.desktopTaskbarPillCapHeight,
                                shape = taskbarChrome.titleCapShape,
                                modifier = Modifier.clearAndSetSemantics {
                                    testTag = "desktop_taskbar_lcars_pill_cap"
                                },
                            )
                        }

                        // 1. Inline Nearby Chat form (responsive width cap, 26dp minimum height, SAY submit)
                        CompositionLocalProvider(
                            LocalWorldInputController provides (LocalWorldInputController.current ?: state.host.worldInput),
                        ) {
                            DesktopInlineChatInput(
                                value = chatController.draft,
                                onValueChange = chatController::updateDraft,
                                onSubmit = chatController::submit,
                                minWidth = widthCaps.chatMinWidth,
                                maxWidth = widthCaps.chatMaxWidth,
                                height = DESKTOP_CHAT_INPUT_HEIGHT,
                                enabled = desktop.isConnected,
                                onReturnFocusToViewport = desktop.onReturnFocusToViewport,
                                shape = quickChatShape,
                            )
                        }

                        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                        val useFlatWireframeOverflowChrome = look.usesFlatWireframeOverflowChrome()
                        val skipEdgeFadeMask = useFlatWireframeOverflowChrome || look.usesRetroBevelChrome()
                        val overflowRuleWidth = resolveShellRuleWidth(look.controlBorderWidth)
                        val overflowDividerColor = resolveFlatWireframeOverflowDividerColor(look, cs, barContainerColor)
                        val overflowChevronTint = resolveAdaptiveNavOverflowChevronTint(
                            colorScheme = contentCs,
                            look = look,
                            surfaceTreatment = state.look.surfaceTreatment,
                            fadeColor = barContainerColor,
                            glassEnabled = glassEnabled,
                        )

                        // 2. Open & minimized floater window pills
                        val taskbarLabelTextTransform = if (isArtDeco) {
                            state.look.desktopAdaptation.menuBar.textTransform
                        } else {
                            taskbarChrome.labelTextTransform
                        }
                        val taskbarLabelLetterSpacing = if (isArtDeco) {
                            state.look.desktopAdaptation.menuBar.letterSpacingEm.em
                        } else {
                            TextUnit.Unspecified
                        }
                        val isDesktopFloatersMode = state.splitMode == SplitCockpitMode.DESKTOP_FLOATERS
                        val openFloaters = remember(desktop.floaters) { desktop.floaters.filter { it.isOpen } }
                        DesktopTaskbarOverflowStrip(
                            modifier = Modifier.weight(1f),
                            fillStripWidth = true,
                            horizontalArrangement = dockHorizontalArrangement,
                            isRtl = isRtl,
                            useFlatWireframeOverflowChrome = useFlatWireframeOverflowChrome,
                            skipEdgeFadeMask = skipEdgeFadeMask,
                            dividerColor = overflowDividerColor,
                            ruleWidth = overflowRuleWidth,
                            chevronTint = overflowChevronTint,
                            barContainerColor = barContainerColor,
                            stripTestTag = "desktop_taskbar_floater_pills",
                            startChevronTestTag = "desktop_taskbar_floater_pills_overflow_start",
                            endChevronTestTag = "desktop_taskbar_floater_pills_overflow_end",
                        ) {
                            openFloaters.forEach { floater ->
                                val stateKey = when {
                                    floater.isFocused -> "active"
                                    floater.isMinimized -> "minimized"
                                    else -> "unfocused"
                                }
                                val pillSound = resolveDesktopFloaterPillSound(
                                    floater = floater,
                                    isDesktopFloatersMode = isDesktopFloatersMode,
                                )
                                DesktopTaskbarWindowPill(
                                    title = desktopTaskbarFloaterTitle(floater),
                                    isFocused = floater.isFocused,
                                    isMinimized = floater.isMinimized,
                                    onClick = { desktop.onFloaterPillClick(floater.id) },
                                    shape = controlShape,
                                    sound = pillSound,
                                    useStargateLockBar = isStargateCommand,
                                    lockBarTestTag = if (isStargateCommand) "desktop_floater_pill_stargate_lock_${floater.id}" else null,
                                    badgeCount = floater.unreadCount,
                                    badgeTestTag = "desktop_floater_pill_badge_${floater.id}",
                                    textTransform = taskbarLabelTextTransform,
                                    letterSpacing = taskbarLabelLetterSpacing,
                                    activeFontWeight = taskbarChrome.activeLabelFontWeight,
                                    inactiveFontWeight = taskbarChrome.inactiveLabelFontWeight,
                                    modifier = Modifier
                                        .linkpointBringIntoViewOnFocus()
                                        .testTag("desktop_floater_pill_${floater.id}_$stateKey"),
                                )
                            }
                        }

                        // 3. CAM HUD toggle
                        DesktopTaskbarToggleButton(
                            accessibleLabel = stringResource(R.string.shell_desktop_cam_hud_cd),
                            active = desktop.camHudActive,
                            enabled = true,
                            onClick = desktop.onToggleCamHud,
                            shape = controlShape,
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                            activeIndicatorTestTag = "desktop_taskbar_cam_hud_active_indicator",
                            sound = { nextVisible ->
                                if (nextVisible) UiInteractionSound.DRAWER_OPEN else UiInteractionSound.DRAWER_CLOSE
                            },
                            modifier = Modifier.testTag("desktop_taskbar_cam_hud_toggle"),
                        ) { contentColor ->
                            Icon(
                                imageVector = LinkpointIcons.Media.Video,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = LookResolver.applyDesktopTextTransform(
                                    stringResource(R.string.shell_desktop_cam_hud),
                                    taskbarLabelTextTransform,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                letterSpacing = taskbarLabelLetterSpacing,
                                fontWeight = if (taskbarChrome.useMonospaceDockLabels) {
                                    FontWeight.SemiBold
                                } else if (desktop.camHudActive) {
                                    taskbarChrome.activeLabelFontWeight
                                } else {
                                    taskbarChrome.inactiveLabelFontWeight
                                },
                                color = contentColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // 4. 8 default dock buttons from the 12-item CBTN palette
                        DesktopTaskbarOverflowStrip(
                            modifier = Modifier.widthIn(max = widthCaps.dockMaxWidth),
                            fillStripWidth = false,
                            horizontalArrangement = dockHorizontalArrangement,
                            isRtl = isRtl,
                            useFlatWireframeOverflowChrome = useFlatWireframeOverflowChrome,
                            skipEdgeFadeMask = skipEdgeFadeMask,
                            dividerColor = overflowDividerColor,
                            ruleWidth = overflowRuleWidth,
                            chevronTint = overflowChevronTint,
                            barContainerColor = barContainerColor,
                            stripTestTag = "desktop_taskbar_dock_buttons",
                            startChevronTestTag = "desktop_taskbar_dock_overflow_start",
                            endChevronTestTag = "desktop_taskbar_dock_overflow_end",
                        ) {
                            desktop.dockButtons.forEach { btn ->
                                val dockSound = resolveDesktopDockButtonSound(
                                    buttonId = btn.id,
                                    isDesktopFloatersMode = isDesktopFloatersMode,
                                )
                                DesktopTaskbarToggleButton(
                                    accessibleLabel = stringResource(btn.id.contentDescriptionRes),
                                    active = btn.active,
                                    enabled = btn.enabled,
                                    onClick = { desktop.onDockButtonClick(btn.id) },
                                    shape = controlShape,
                                    activeIndicatorTestTag = "desktop_dock_active_${btn.id.id}",
                                    sound = dockSound,
                                    modifier = Modifier
                                        .linkpointBringIntoViewOnFocus()
                                        .testTag("desktop_dock_btn_${btn.id.id}"),
                                ) { contentColor ->
                                    Text(
                                        text = LookResolver.applyDesktopTextTransform(
                                            stringResource(btn.id.labelRes),
                                            taskbarChrome.labelTextTransform,
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = if (taskbarChrome.useMonospaceDockLabels) {
                                                look.monoFontFamily
                                            } else {
                                                look.bodyFontFamily
                                            },
                                            fontSize = metadataFontSize(10.sp),
                                            lineHeight = metadataLineHeight(10.sp, 14.sp),
                                        ),
                                        fontWeight = if (taskbarChrome.useMonospaceDockLabels) {
                                            if (btn.active) FontWeight.Bold else FontWeight.Medium
                                        } else if (btn.active) {
                                            taskbarChrome.activeLabelFontWeight
                                        } else {
                                            taskbarChrome.inactiveLabelFontWeight
                                        },
                                        color = contentColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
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

@Composable
private fun DesktopTaskbarOverflowStrip(
    modifier: Modifier,
    fillStripWidth: Boolean,
    horizontalArrangement: Arrangement.Horizontal,
    isRtl: Boolean,
    useFlatWireframeOverflowChrome: Boolean,
    skipEdgeFadeMask: Boolean,
    dividerColor: Color,
    ruleWidth: Dp,
    chevronTint: Color,
    barContainerColor: Color,
    stripTestTag: String,
    startChevronTestTag: String,
    endChevronTestTag: String,
    content: @Composable RowScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val canScrollBackward by remember(scrollState) {
        derivedStateOf { scrollState.canScrollBackward }
    }
    val canScrollForward by remember(scrollState) {
        derivedStateOf { scrollState.canScrollForward }
    }
    Box(
        modifier = modifier.desktopDockFlatOverflowEdgeDividers(
            showStart = canScrollBackward,
            showEnd = canScrollForward,
            enabled = useFlatWireframeOverflowChrome,
            dividerColor = dividerColor,
            dividerWidth = ruleWidth,
        ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .then(if (fillStripWidth) Modifier.fillMaxWidth() else Modifier)
                .desktopDockEdgeFadeMask(
                    showStart = canScrollBackward,
                    showEnd = canScrollForward,
                    useFlatWireframeChrome = skipEdgeFadeMask,
                )
                .horizontalScroll(scrollState)
                .desktopHorizontalWheelScroll(scrollState)
                .testTag(stripTestTag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = horizontalArrangement,
            content = content,
        )
        if (canScrollBackward || canScrollForward) {
            Box(modifier = Modifier.matchParentSize()) {
                if (canScrollBackward) {
                    DesktopOverflowChevronButton(
                        isStart = true,
                        isRtl = isRtl,
                        scrollState = scrollState,
                        tint = chevronTint,
                        useFlatWireframeOverflowChrome = useFlatWireframeOverflowChrome,
                        ruleWidth = ruleWidth,
                        surfaceBackground = barContainerColor,
                        testTag = startChevronTestTag,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .fillMaxHeight(),
                    )
                }
                if (canScrollForward) {
                    DesktopOverflowChevronButton(
                        isStart = false,
                        isRtl = isRtl,
                        scrollState = scrollState,
                        tint = chevronTint,
                        useFlatWireframeOverflowChrome = useFlatWireframeOverflowChrome,
                        ruleWidth = ruleWidth,
                        surfaceBackground = barContainerColor,
                        testTag = endChevronTestTag,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}
