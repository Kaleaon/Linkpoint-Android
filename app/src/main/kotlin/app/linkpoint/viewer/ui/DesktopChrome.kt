package app.linkpoint.viewer.ui

import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import app.linkpoint.viewer.ui.components.DesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.DesktopDropdownMenuItemRow
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.DesktopStatusActionButton
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LcarsPillCap
import app.linkpoint.viewer.ui.components.LcarsSweepBar
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import java.util.Locale

internal fun formatDesktopClockTime(
    timestampMs: Long = System.currentTimeMillis(),
    locale: Locale = Locale.getDefault(),
): String = LocaleFormatters.formatLocalizedShortTime(timestampMs, locale = locale)

internal val DESKTOP_MENU_BAR_HEIGHT = 48.dp
internal val DESKTOP_CHROME_TASKBAR_HEIGHT = 48.dp
internal val DESKTOP_DROPDOWN_MIN_WIDTH = 216.dp
internal val DESKTOP_DROPDOWN_ITEM_MIN_HEIGHT = 32.dp
internal val DESKTOP_CHAT_INPUT_MIN_WIDTH = 260.dp
internal val DESKTOP_CHAT_INPUT_MAX_WIDTH = 340.dp
internal val DESKTOP_CHAT_INPUT_HEIGHT = 48.dp
internal val DESKTOP_FLOATER_PILLS_MIN_WIDTH = 120.dp

internal val DESKTOP_FROSTED_CAPSULE_RADIUS: Dp = 999.dp

internal fun Modifier.consumeDesktopOverlayPointers(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            event.changes.forEach { change ->
                if (!change.isConsumed) change.consume()
            }
            if (event.changes.none { it.pressed }) break
        }
    }
}

/**
 * Dedicated desktop workspace shell pairing the 32dp [DesktopMenuBar] and 40dp [DesktopTaskbar]
 * (72dp total vertical chrome) around the 3D world and desktop floaters.
 *
 * For frosted capsule packs ([NavChrome.LIQUID_GLASS] and [NavChrome.ORBITAL_HUD]), renders the
 * menu bar and taskbar as floating frosted capsule overlays over full-bleed content while reporting
 * [LocalShellOverlayInsets] and [LocalShellTopOverlayInsetReporter] (mirroring [LiquidGlassShell]).
 * All other packs (including non-capsule frosted packs like `POLISHED` and `PSP_XMB`) retain
 * [ShellScaffoldFrame], with `PSP_XMB` layering [XmbSilkWaveBackdrop] behind a transparent
 * scaffold frame.
 */
@Composable
internal fun DesktopWorkspaceShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    if (LookResolver.usesFrostedCapsuleFloaterCorners(state.layout)) {
        val cs = MaterialTheme.colorScheme
        val density = LocalDensity.current
        val isWorldDestination = state.selectedDestination == NavDestination.WORLD

        var topBarHeightPx by remember { mutableIntStateOf(0) }
        var bottomBarHeightPx by remember { mutableIntStateOf(0) }
        val topOverlayInsetDp = with(density) { topBarHeightPx.toDp() }
        val taskbarChromeHeightDp = with(density) { bottomBarHeightPx.toDp() }
        val uncoveredBottomSafeAreaPx = (safeAreaChromeInsets().getBottom(density) - WindowInsets.ime.getBottom(density))
            .coerceAtLeast(0)
        val bottomOverlayInsetDp = with(density) { (bottomBarHeightPx + uncoveredBottomSafeAreaPx).toDp() }

        val topInsetReporter = LocalShellTopOverlayInsetReporter.current
        DisposableEffect(topInsetReporter, topOverlayInsetDp) {
            topInsetReporter?.invoke(topOverlayInsetDp)
            onDispose {
                topInsetReporter?.invoke(0.dp)
            }
        }

        val overlayInsets = remember(topOverlayInsetDp, bottomOverlayInsetDp) {
            PaddingValues(
                top = topOverlayInsetDp,
                bottom = bottomOverlayInsetDp,
            )
        }

        var coveredSafeAreaSides: WindowInsetsSides? = null
        if (topOverlayInsetDp > 0.dp) {
            coveredSafeAreaSides = coveredSafeAreaSides?.plus(WindowInsetsSides.Top) ?: WindowInsetsSides.Top
        }
        if (bottomOverlayInsetDp > 0.dp) {
            coveredSafeAreaSides = coveredSafeAreaSides?.plus(WindowInsetsSides.Bottom) ?: WindowInsetsSides.Bottom
        }
        val coveredSafeAreaInsets = coveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }

        var uncoveredSafeAreaSides: WindowInsetsSides = WindowInsetsSides.Horizontal
        if (topOverlayInsetDp <= 0.dp) {
            uncoveredSafeAreaSides += WindowInsetsSides.Top
        }
        if (bottomOverlayInsetDp <= 0.dp) {
            uncoveredSafeAreaSides += WindowInsetsSides.Bottom
        }
        val uncoveredSafeAreaInsets = safeAreaChromeInsets().only(uncoveredSafeAreaSides)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("desktop_workspace_frosted_shell"),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!isWorldDestination) {
                            Modifier
                                .background(cs.background)
                                .windowInsetsPadding(uncoveredSafeAreaInsets)
                                .consumeWindowInsets(uncoveredSafeAreaInsets)
                        } else {
                            Modifier
                        },
                    )
                    .imePadding()
                    .then(
                        if (coveredSafeAreaInsets != null) {
                            Modifier.consumeWindowInsets(coveredSafeAreaInsets)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                CompositionLocalProvider(LocalShellOverlayInsets provides overlayInsets) {
                    content()
                }
            }

            val snackbarWindowInsets = safeSnackbarInsets()
                .only(WindowInsetsSides.Bottom)
                .add(WindowInsets(bottom = taskbarChromeHeightDp))
                .union(safeAreaChromeInsets().only(WindowInsetsSides.Horizontal))
            LinkpointSnackbarHost(
                hostState = state.snack,
                modifier = Modifier.align(Alignment.BottomCenter),
                windowInsets = snackbarWindowInsets,
                applyWorldBottomClearance = true,
            )

            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .onSizeChanged { topBarHeightPx = it.height },
            ) {
                DesktopMenuBar(state = state)
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .safeBottomBarOrImePadding(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { bottomBarHeightPx = it.height },
                ) {
                    DesktopTaskbar(
                        state = state,
                        applyBottomInsets = false,
                    )
                }
            }
        }
        return
    }

    val isPspXmb = state.layout.navChrome == NavChrome.PSP_XMB
    val scaffold: @Composable () -> Unit = {
        ShellScaffoldFrame(
            state = state,
            containerColor = if (isPspXmb) Color.Transparent else MaterialTheme.colorScheme.background,
            hideBottomBarOnWide = false,
            hideBottomBarOnIme = false,
            hideTopBarWhenHeaderMerged = false,
            consumeStartInsetForRail = false,
            topBar = {
                DesktopMenuBar(state = state)
            },
            bottomBar = {
                DesktopTaskbar(state = state)
            },
            content = content,
        )
    }
    if (isPspXmb) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            // Serene PSP XMB undulating silk wave ribbon atmosphere (paused behind the 3D world viewport)
            XmbSilkWaveBackdrop(
                animate = shouldAnimateDesktopSilkWaveBackdrop(
                    glassEffectsEnabled = LocalGlassEffectsEnabled.current,
                    selectedDestination = state.selectedDestination,
                ),
            )
            scaffold()
        }
    } else {
        scaffold()
    }
}

/**
 * Resolves the bar border for [DesktopMenuBar] and [DesktopTaskbar].
 * Omits the flat border under sharp retro [SurfaceTreatment.BEVEL] packs (`WIN95_CLASSIC`,
 * `WINAMP_CLASSIC`) so the 0dp 3D bevel frame remains unobstructed, and under borderless
 * [CardStyle.TONAL] packs (`M3_EXPRESSIVE`) whose [ResolvedLook.panelBorder] is `null`;
 * otherwise prefers the contrast-verified [ResolvedLook.panelBorder] and falls back to
 * [ResolvedLook.borderStroke] when a non-tonal layout pack defines no panel border.
 */
internal fun resolveDesktopBarBorder(
    look: ResolvedLook,
    fallbackColor: Color,
    isSharpBevel: Boolean = LookResolver.isSharpBevel(LayoutPacks.byKey(look.layoutKey)),
): BorderStroke? = if (isSharpBevel || (look.look.card == CardStyle.TONAL && look.panelBorder == null)) {
    null
} else {
    look.panelBorder ?: look.borderStroke(fallbackColor)
}

/** Resolves the bar container fill color for [DesktopMenuBar] and [DesktopTaskbar]. */
internal fun resolveDesktopBarContainerColor(
    colorScheme: ColorScheme,
    showLcarsSweep: Boolean = false,
    isSharpBevel: Boolean = false,
    isGlossTreatment: Boolean = false,
    isAquaPorcelain: Boolean = false,
    useFrostedGlass: Boolean = false,
): Color = when {
    showLcarsSweep -> colorScheme.background
    isSharpBevel -> colorScheme.surface
    isGlossTreatment || isAquaPorcelain || useFrostedGlass -> colorScheme.surfaceContainerHigh
    else -> colorScheme.surfaceContainer
}

internal data class MacAquaMenuBarColors(
    val contentColor: Color,
    val secondaryContentColor: Color,
    val balanceColor: Color,
)

/**
 * Pure, JVM-testable contrast-verified foreground colors for Mac OS Aqua pinstripe menu bars.
 * Enforces [MacAquaAccessibilityPolicy.textFloor] (`>= 4.5:1` in standard mode, `>= 7.0:1` in
 * High-Contrast mode) against the pinstripe base (`surfaceContainerHigh`) and, when
 * [MacAquaAccessibilityPolicy.allowPinstripe] is `true`, against the horizontal pinstripe stripe
 * (`onSurface` at 10% alpha over `surfaceContainerHigh`).
 */
internal fun resolveMacAquaMenuBarColors(
    colorScheme: ColorScheme,
    policy: MacAquaAccessibilityPolicy,
): MacAquaMenuBarColors {
    val pinstripeBase = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val pinstripeStripe = ColorContrast.compositeOver(
        foreground = colorScheme.onSurface.copy(alpha = 0.10f),
        background = pinstripeBase,
    )
    val textFloor = policy.textFloor
    fun ensureContrast(preferred: Color, alternate: Color): Color {
        val candidate = ColorContrast.bestOnColor(
            container = pinstripeBase,
            preferred = preferred,
            alternate = alternate,
            minRatio = textFloor,
        )
        if (!policy.allowPinstripe || ColorContrast.contrastRatio(candidate, pinstripeStripe) >= textFloor) {
            return candidate
        }
        return ColorContrast.ensureMinContrastAgainstBoth(
            fg = candidate,
            bg1 = pinstripeBase,
            bg2 = pinstripeStripe,
            minRatio = textFloor,
        )
    }
    val contentColor = ensureContrast(colorScheme.onSurface, colorScheme.onBackground)
    val secondaryContentColor = ensureContrast(colorScheme.onSurfaceVariant, contentColor)
    val balanceColor = ensureContrast(colorScheme.primary, contentColor)
    return MacAquaMenuBarColors(
        contentColor = contentColor,
        secondaryContentColor = secondaryContentColor,
        balanceColor = balanceColor,
    )
}

/**
 * 32dp desktop menu bar featuring the 6 `FMENU` dropdowns (`File`, `Edit`, `View`, `World`,
 * `Build`, `Help`), dynamic 20-floater `View` checkmarks, full WAI-ARIA keyboard traversal,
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
    val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(
        desktopAdaptation = state.look.desktopAdaptation,
        isSharpBevel = isSharpBevel,
        isChamfer = state.layout.look.card == CardStyle.CHAMFER,
        flatOverlayChrome = state.look.flatOverlayChrome,
    )
    val isGlossTreatment = state.look.surfaceTreatment == SurfaceTreatment.GLOSS
    val isGloss = isGlossTreatment && glassEnabled
    val isFrosted = state.look.surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedCapsuleChrome = LookResolver.usesFrostedCapsuleFloaterCorners(state.layout)
    val useFrostedGlass = isFrosted && glassEnabled
    val isAquaPorcelain = state.look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val isArtDeco = state.layout.navChrome == NavChrome.LEFT_RAIL
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val showLcarsSweep = menuBarChrome.showElbowBar
    val triggerMinHeight = menuBarChrome.height.coerceAtLeast(DESKTOP_MIN_TARGET_SIZE)
    val barContainerColor = resolveDesktopBarContainerColor(
        colorScheme = cs,
        showLcarsSweep = showLcarsSweep,
        isSharpBevel = isSharpBevel,
        isGlossTreatment = isGlossTreatment,
        useFrostedGlass = useFrostedGlass,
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
    val stargateColors = if (isStargateCommand) stargateTacticalColors(cs, surfaceBackground = barContainerColor) else null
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
    val barBorder = if (isGloss || useFrostedGlass || showLcarsSweep || isArtDeco || isStargateCommand) {
        null
    } else {
        resolveDesktopBarBorder(state.look, cs.outlineVariant, isSharpBevel = isSharpBevel)
    }
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(
        shadowPolicy = state.look.shadowPolicy,
        cardElevation = state.look.cardElevation,
        surfaceTreatment = state.look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val barShape = if (useFrostedCapsuleChrome) RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS) else RectangleShape
    val barCornerRadius = if (useFrostedCapsuleChrome) DESKTOP_FROSTED_CAPSULE_RADIUS else 0.dp
    val frostedMargin = state.layout.spacingUnit
    val menuBarSurfaceModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = menuBarChrome.height)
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
                    val menuBarWidth = maxWidth
                    val menuBarHorizontalPadding = LookResolver.resolveDesktopCapsuleBarHorizontalPadding(
                        layout = state.layout,
                        basePadding = if (useFrostedCapsuleChrome) {
                            LocalLinkpointDensity.current.listSpacing
                        } else {
                            LocalLinkpointDensity.current.compactSpacing
                        },
                        barHeight = maxOf(menuBarChrome.height, triggerMinHeight),
                        verticalPadding = 0.dp,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = menuBarChrome.height)
                            .padding(horizontal = menuBarHorizontalPadding, vertical = 0.dp),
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
                if (lcarsSweepColors != null) {
                    LcarsSweepBar(
                        height = 6.dp,
                        primaryColor = lcarsSweepColors.primarySweepColor,
                        secondaryColor = lcarsSweepColors.secondarySweepColor,
                        tertiaryColor = lcarsSweepColors.tertiarySweepColor,
                        endCapShape = menuBarChrome.titleCapShape,
                        modifier = Modifier.clearAndSetSemantics {
                            testTag = "desktop_menu_bar_lcars_sweep_bar"
                        },
                    )
                }
                if (stargateColors != null) {
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = stargateColors.divider,
                        modifier = Modifier.testTag("desktop_menu_bar_stargate_divider"),
                    )
                }
                if (isArtDeco) {
                    ArtDecoRuleHeaderDivider(
                        modifier = Modifier.testTag("desktop_menu_bar_art_deco_divider"),
                        metallic = lp.metallic,
                        fallbackAccent = cs.primary,
                        showSteppedTicks = true,
                        surfaceBackground = barContainerColor,
                    )
                }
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
 * Reusable interactive 6-menu button strip (`File`, `Edit`, `View`, `World`, `Build`, `Help`)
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
        val target = navState.restoreFocusToMenuIndex
        if (target != null && target in headerFocusRequesters.indices) {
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
    val skipEdgeFadeMask = useFlatWireframeOverflowChrome || look.usesRetroBevelChrome()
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
                dividerColor = cs.outline,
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
                    val result = DesktopMenuNavigationReducer.onKeyDown(
                        state = navState,
                        key = keyEvent.key,
                        floaters = desktopChrome.floaters,
                        canUndo = desktopChrome.canUndoBuild,
                        canRedo = desktopChrome.canRedoBuild,
                        isConnected = desktopChrome.isConnected,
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
                            if (navState.focusedMenuIndex != index) {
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
                                val result = DesktopMenuNavigationReducer.onKeyDown(
                                    state = navState,
                                    key = keyEvent.key,
                                    floaters = desktopChrome.floaters,
                                    canUndo = desktopChrome.canUndoBuild,
                                    canRedo = desktopChrome.canRedoBuild,
                                    isConnected = desktopChrome.isConnected,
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
                                    modifier = Modifier.padding(vertical = 2.dp),
                                    color = cs.outlineVariant,
                                    style = ThemedDividerStyle.SUBTLE,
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

@Composable
internal fun DesktopMenuTelemetryStrip(
    state: ShellChromeState,
    barColors: DesktopBarForegroundColors? = null,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainer,
    menuBarWidth: Dp? = null,
    stargateTelemetryLayout: DesktopMenuStargateTelemetryLayout? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val telemetryLayout = menuBarWidth?.let { width ->
        resolveDesktopMenuTelemetryLayout(
            menuBarWidth = width,
            fontScale = currentEffectiveFontScale(),
        )
    }
    val telemetry = state.telemetry
    val isConnected = telemetry?.connectionState == ConnectionState.CONNECTED
    val regionName = telemetry?.regionName?.trim()?.takeIf { it.isNotEmpty() && isConnected } ?: "—"
    val maturity = telemetry?.regionMaturity?.trim()?.takeIf { it.isNotEmpty() && isConnected }
    val regionText = if (maturity != null) "$regionName [$maturity]" else regionName
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val fpsText = stringResource(R.string.world_lag_meter_fps_value, fpsValue?.toString() ?: "—")
    val balanceLabel = state.balance.ifBlank { stringResource(R.string.commerce_linden_placeholder) }
    val clockLabel = state.desktopChrome.clockText.ifBlank { "—" }

    val balanceColor = barColors?.accentText ?: cs.primary
    val regionColor = barColors?.primaryText ?: cs.onSurface
    val secondaryTelemetryColor = barColors?.secondaryText ?: cs.onSurfaceVariant

    val isSharpBevel = LookResolver.isSharpBevel(look)
    val controlShape = LookResolver.resolveDesktopMenuBarChrome(
        desktopAdaptation = look.desktopAdaptation,
        isSharpBevel = isSharpBevel,
        isChamfer = look.look.card == CardStyle.CHAMFER,
    ).controlShape
    val showRegion = telemetryLayout?.showRegion ?: true
    val regionMaxWidth = telemetryLayout?.regionMaxWidth ?: DESKTOP_MENU_REGION_WIDE_MAX_WIDTH
    val showFps = telemetryLayout?.showFps ?: true
    val showClock = telemetryLayout?.showClock ?: true
    Row(
        modifier = Modifier
            .testTag("desktop_menu_status_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (isStargateCommand) {
            val resolvedStargateLayout = stargateTelemetryLayout
                ?: telemetryLayout?.stargate
                ?: DesktopMenuStargateTelemetryLayout(
                    showChevronStrip = true,
                    showReadout = true,
                    stripWidth = DESKTOP_MENU_STARGATE_STRIP_WIDE_WIDTH,
                    readoutMaxWidth = DESKTOP_MENU_STARGATE_READOUT_MAX_WIDTH,
                )
            val stargateColors = stargateTacticalColors(cs, surfaceBackground = surfaceBackground)
            val activeSector = StargateChevronSector.forDestination(state.selectedDestination)
            val sectorLabelUpper = stringResource(activeSector.labelRes).uppercase(activeLocale)
            val destinationLabel = localizedTabLabel(
                destination = state.selectedDestination,
                casing = ShellTabLabelCasing.DEFAULT,
                useRailLabel = true,
            )
            if (resolvedStargateLayout.showChevronStrip && resolvedStargateLayout.stripWidth > 0.dp) {
                StargateChevronStrip(
                    activeSector = activeSector,
                    destinationLabel = destinationLabel,
                    surfaceBackground = surfaceBackground,
                    // Canvas is backed by a Spacer: a minimum-only height can
                    // leave its drawing height at zero. Give this graphic concrete
                    // bounds while still scaling its height with Large Type.
                    modifier = Modifier.size(
                        width = resolvedStargateLayout.stripWidth,
                        height = 10.dp * currentEffectiveFontScale().coerceAtLeast(1f),
                    ),
                )
            }
            if (resolvedStargateLayout.showReadout && resolvedStargateLayout.readoutMaxWidth > 0.dp) {
                Text(
                    text = stringResource(
                        R.string.shell_design_pack_chv_0_locked,
                        activeSector.chevronNumber,
                        sectorLabelUpper,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = stargateColors.labelColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = resolvedStargateLayout.readoutMaxWidth)
                        .testTag("stargate_chevron_readout"),
                )
            }
        }
        DesktopStatusActionButton(
            onClick = state.onOpenBalance,
            shape = controlShape,
            modifier = Modifier.testTag("desktop_status_balance"),
        ) {
            Text(
                text = balanceLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                fontWeight = FontWeight.SemiBold,
                color = balanceColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showRegion && regionMaxWidth > 0.dp) {
            Text(
                text = regionText,
                style = MaterialTheme.typography.labelSmall,
                color = regionColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = regionMaxWidth)
                    .testTag("desktop_status_region"),
            )
        }
        if (showFps) {
            Text(
                text = fpsText,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                color = secondaryTelemetryColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("desktop_status_fps"),
            )
        }
        if (showClock) {
            Text(
                text = clockLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                color = secondaryTelemetryColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("desktop_status_clock"),
            )
        }
        DesktopStatusActionButton(
            onClick = state.onOpenAppearance,
            shape = controlShape,
            modifier = Modifier.testTag("desktop_status_theme_trigger"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.ThemeStudio,
                contentDescription = stringResource(R.string.shell_desktop_theme_studio),
                tint = secondaryTelemetryColor,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
