package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.DesktopBuildCommand
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopDockAlignment
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import app.linkpoint.viewer.ui.components.DesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.DesktopDropdownMenuItemRow
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.DesktopStatusActionButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarToggleButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarWindowPill
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import kotlinx.coroutines.launch
import java.util.Locale

internal fun formatDesktopClockTime(timestampMs: Long = System.currentTimeMillis()): String = LocaleFormatters.formatLocalizedShortTime(timestampMs)

internal val DESKTOP_MENU_BAR_HEIGHT = 48.dp
internal val DESKTOP_CHROME_TASKBAR_HEIGHT = 48.dp
internal val DESKTOP_DROPDOWN_MIN_WIDTH = 216.dp
internal val DESKTOP_DROPDOWN_ITEM_MIN_HEIGHT = 32.dp
internal val DESKTOP_CHAT_INPUT_MIN_WIDTH = 260.dp
internal val DESKTOP_CHAT_INPUT_MAX_WIDTH = 340.dp
internal val DESKTOP_CHAT_INPUT_HEIGHT = 48.dp
internal val DESKTOP_FLOATER_PILLS_MIN_WIDTH = 120.dp
private val DESKTOP_FLOATER_PILLS_WIDE_RESERVE = 230.dp
private val DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT = 1200.dp
private val DESKTOP_TASKBAR_CAM_HUD_RESERVE = 120.dp
private val DESKTOP_TASKBAR_HORIZONTAL_OVERHEAD = 48.dp
private val DESKTOP_TASKBAR_WIDE_BREAKPOINT = 1024.dp
private val DESKTOP_DOCK_OVERFLOW_EDGE_FADE_WIDTH = 16.dp
private val DESKTOP_MENU_STARGATE_READOUT_BREAKPOINT = 960.dp
private val DESKTOP_MENU_STARGATE_MEDIUM_BREAKPOINT = 700.dp
private val DESKTOP_MENU_STARGATE_STRIP_WIDE_WIDTH = 96.dp
private val DESKTOP_MENU_STARGATE_STRIP_MEDIUM_WIDTH = 76.dp
private val DESKTOP_MENU_STARGATE_STRIP_COMPACT_WIDTH = 64.dp
private val DESKTOP_MENU_STARGATE_READOUT_MAX_WIDTH = 224.dp

internal data class DesktopMenuStargateTelemetryLayout(
    val showChevronStrip: Boolean,
    val showReadout: Boolean,
    val stripWidth: Dp,
    val readoutMaxWidth: Dp,
)

/**
 * Computes responsive Stargate chevron telemetry visibility and widths inside [DesktopMenuBar]
 * so `stargate_chevron_readout` collapses first on constrained widths or elevated font scales
 * before balance, region, FPS, clock, or theme studio triggers can truncate or clip.
 */
internal fun resolveDesktopMenuStargateTelemetryLayout(
    menuBarWidth: Dp,
    fontScale: Float = 1f,
): DesktopMenuStargateTelemetryLayout {
    val effectiveWidth = (menuBarWidth.value / fontScale.coerceAtLeast(1f)).dp
    return when {
        effectiveWidth >= DESKTOP_MENU_STARGATE_READOUT_BREAKPOINT -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = true,
            stripWidth = DESKTOP_MENU_STARGATE_STRIP_WIDE_WIDTH,
            readoutMaxWidth = DESKTOP_MENU_STARGATE_READOUT_MAX_WIDTH,
        )

        effectiveWidth >= DESKTOP_MENU_STARGATE_MEDIUM_BREAKPOINT -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = false,
            stripWidth = DESKTOP_MENU_STARGATE_STRIP_MEDIUM_WIDTH,
            readoutMaxWidth = 0.dp,
        )

        else -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = false,
            stripWidth = DESKTOP_MENU_STARGATE_STRIP_COMPACT_WIDTH,
            readoutMaxWidth = 0.dp,
        )
    }
}

internal data class DesktopTaskbarWidthCaps(
    val chatMinWidth: Dp,
    val chatMaxWidth: Dp,
    val dockMaxWidth: Dp,
)

/**
 * Computes responsive width caps for the unweighted Nearby Chat form and dock buttons strip in
 * [DesktopTaskbar] so the weighted floater-pills strip always retains visible width while all
 * eight default dock buttons fit cleanly at `1024.dp` (including floating-margin themes such as
 * Mac Aqua whose inner width is `1000.dp`).
 */
internal fun resolveDesktopTaskbarWidthCaps(
    taskbarWidth: Dp,
    fontScale: Float = 1f,
): DesktopTaskbarWidthCaps {
    val chatMinWidth = if (taskbarWidth >= DESKTOP_TASKBAR_WIDE_BREAKPOINT) {
        DESKTOP_CHAT_INPUT_MIN_WIDTH
    } else {
        (taskbarWidth * 0.24f).coerceIn(140.dp, DESKTOP_CHAT_INPUT_MIN_WIDTH)
    }
    val chatWidthRatio = DESKTOP_CHAT_INPUT_MIN_WIDTH.value / DESKTOP_TASKBAR_WIDE_BREAKPOINT.value
    val chatMaxWidth = (taskbarWidth * chatWidthRatio)
        .coerceIn(160.dp, DESKTOP_CHAT_INPUT_MAX_WIDTH)
    val floaterPillsReserve = when {
        taskbarWidth >= DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT -> DESKTOP_FLOATER_PILLS_WIDE_RESERVE

        taskbarWidth <= DESKTOP_TASKBAR_WIDE_BREAKPOINT -> DESKTOP_FLOATER_PILLS_MIN_WIDTH

        else -> {
            val fraction = (
                (taskbarWidth - DESKTOP_TASKBAR_WIDE_BREAKPOINT).value /
                    (DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT - DESKTOP_TASKBAR_WIDE_BREAKPOINT).value
                ).coerceIn(0f, 1f)
            DESKTOP_FLOATER_PILLS_MIN_WIDTH +
                (DESKTOP_FLOATER_PILLS_WIDE_RESERVE - DESKTOP_FLOATER_PILLS_MIN_WIDTH) * fraction
        }
    }
    val camHudReserve = DESKTOP_TASKBAR_CAM_HUD_RESERVE +
        ((fontScale - 1f).coerceAtLeast(0f) * 60f).dp
    val dockMaxWidth = (
        taskbarWidth -
            chatMaxWidth -
            floaterPillsReserve -
            camHudReserve -
            DESKTOP_TASKBAR_HORIZONTAL_OVERHEAD
        ).coerceAtLeast(160.dp)
    return DesktopTaskbarWidthCaps(
        chatMinWidth = chatMinWidth,
        chatMaxWidth = chatMaxWidth,
        dockMaxWidth = dockMaxWidth,
    )
}

private fun Modifier.desktopDockEdgeFadeMask(
    showStart: Boolean,
    showEnd: Boolean,
    fadeWidth: Dp = DESKTOP_DOCK_OVERFLOW_EDGE_FADE_WIDTH,
): Modifier {
    if (!showStart && !showEnd) return this
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadeWidthPx = fadeWidth.toPx().coerceAtMost(size.width * 0.45f)
            if (fadeWidthPx > 0f) {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val fadeLeft = if (isRtl) showEnd else showStart
                val fadeRight = if (isRtl) showStart else showEnd
                if (fadeLeft) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, ColorContrast.BLACK),
                            startX = 0f,
                            endX = fadeWidthPx,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(fadeWidthPx, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                if (fadeRight) {
                    val rightStartX = (size.width - fadeWidthPx).coerceAtLeast(0f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(ColorContrast.BLACK, Color.Transparent),
                            startX = rightStartX,
                            endX = size.width,
                        ),
                        topLeft = Offset(rightStartX, 0f),
                        size = Size(size.width - rightStartX, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
}

private val DESKTOP_FROSTED_CAPSULE_RADIUS: Dp = 999.dp

private fun Modifier.consumeDesktopOverlayPointers(): Modifier = pointerInput(Unit) {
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
 * Under [SurfaceTreatment.FROSTED], renders the menu bar and taskbar as floating frosted capsule
 * overlays over full-bleed content while reporting [LocalShellOverlayInsets] and
 * [LocalShellTopOverlayInsetReporter] (mirroring [LiquidGlassShell]). Non-frosted packs retain
 * [ShellScaffoldFrame].
 */
@Composable
internal fun DesktopWorkspaceShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    if (state.look.surfaceTreatment == SurfaceTreatment.FROSTED) {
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

    ShellScaffoldFrame(
        state = state,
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

internal data class MacAquaMenuBarColors(
    val contentColor: Color,
    val secondaryContentColor: Color,
    val balanceColor: Color,
)

/**
 * Pure, JVM-testable contrast-verified foreground colors for Mac OS Aqua pinstripe menu bars.
 * Guarantees WCAG 2.2 AA (`>= 4.5:1`) against both the pinstripe base (`surfaceContainerHigh`)
 * and the horizontal pinstripe stripe (`onSurface` at 10% alpha over `surfaceContainerHigh`).
 */
internal fun resolveMacAquaMenuBarColors(colorScheme: ColorScheme): MacAquaMenuBarColors {
    val pinstripeBase = colorScheme.surfaceContainerHigh
    val pinstripeStripe = ColorContrast.compositeOver(
        foreground = colorScheme.onSurface.copy(alpha = 0.10f),
        background = pinstripeBase,
    )
    fun ensureBoth(preferred: Color, alternate: Color): Color {
        val candidate = ColorContrast.bestOnColor(
            container = pinstripeBase,
            preferred = preferred,
            alternate = alternate,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        return if (ColorContrast.contrastRatio(candidate, pinstripeStripe) >= ColorContrast.WCAG_AA_TEXT) {
            candidate
        } else {
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = candidate,
                bg1 = pinstripeBase,
                bg2 = pinstripeStripe,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
        }
    }
    val contentColor = ensureBoth(colorScheme.onSurface, colorScheme.onBackground)
    val secondaryContentColor = ensureBoth(colorScheme.onSurfaceVariant, contentColor)
    val balanceColor = ensureBoth(colorScheme.primary, contentColor)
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
    val useFrostedGlass = isFrosted && glassEnabled
    val isAquaPorcelain = state.look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val triggerMinHeight = menuBarChrome.height.coerceAtLeast(DESKTOP_MIN_TARGET_SIZE)
    val barContainerColor = if (isGlossTreatment || useFrostedGlass) {
        cs.surfaceContainerHigh
    } else {
        cs.surfaceContainer
    }
    val stargateColors = if (isStargateCommand) {
        stargateTacticalColors(cs, surfaceBackground = barContainerColor)
    } else {
        null
    }
    val aquaMenuColors = if (isAquaPorcelain) {
        resolveMacAquaMenuBarColors(cs)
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
    val barBorder = if (isGloss || useFrostedGlass) {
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
    val barShape = if (isFrosted) RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS) else RectangleShape
    val frostedMargin = state.layout.spacingUnit
    val menuBarSurfaceModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = menuBarChrome.height)
        .then(
            when {
                useFrostedGlass ->
                    Modifier
                        .shadow(chromeElevation, barShape)
                        .themedLiquidGlass(
                            cornerRadius = DESKTOP_FROSTED_CAPSULE_RADIUS,
                            alpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                            refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                            tintOverride = barContainerColor,
                            rimWidth = chromeRuleWidth,
                        )
                        .clip(barShape)
                        .consumeDesktopOverlayPointers()

                isFrosted ->
                    Modifier
                        .clip(barShape)
                        .consumeDesktopOverlayPointers()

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
                        .then(if (isFrosted) Modifier else Modifier.safeTopBarPadding()),
                ) {
                    val stargateTelemetryLayout = if (isStargateCommand) {
                        resolveDesktopMenuStargateTelemetryLayout(
                            menuBarWidth = maxWidth,
                            fontScale = currentEffectiveFontScale(),
                        )
                    } else {
                        null
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = menuBarChrome.height)
                            .padding(horizontal = if (isFrosted) LocalLinkpointDensity.current.listSpacing else 6.dp, vertical = 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        DesktopMenuButtonsRow(
                            desktopChrome = state.desktopChrome,
                            isDesktopFloatersMode = state.splitMode == SplitCockpitMode.DESKTOP_FLOATERS,
                            barContentColor = barColors.primaryText,
                            barExpandedContentColor = barColors.expandedContent,
                            triggerMinHeight = triggerMinHeight,
                            modifier = Modifier.weight(1f),
                        )
                        DesktopMenuTelemetryStrip(
                            state = state,
                            barColors = barColors,
                            surfaceBackground = barContainerColor,
                            stargateTelemetryLayout = stargateTelemetryLayout,
                        )
                    }
                }
                if (stargateColors != null) {
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = stargateColors.divider,
                        modifier = Modifier.testTag("desktop_menu_bar_stargate_divider"),
                    )
                }
            }
        }
    }
    if (isFrosted) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .safeTopBarPadding()
                .padding(start = frostedMargin, end = frostedMargin, top = 4.dp, bottom = 2.dp),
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
                shadowElevation = 0.dp,
                applySurfaceTreatment = false,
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
            applySurfaceTreatment = !isAquaPorcelain,
            content = menuBarContent,
        )
    }
}

/**
 * Reusable interactive 6-menu button strip (`File`, `Edit`, `View`, `World`, `Build`, `Help`)
 * with 216dp minimum dropdown width, 32dp minimum item height, and WAI-ARIA keyboard navigation.
 * Shared by [DesktopMenuBar] and [Win95ClassicShell] in desktop mode.
 */
@Composable
internal fun DesktopMenuButtonsRow(
    desktopChrome: DesktopChromeState,
    modifier: Modifier = Modifier,
    isDesktopFloatersMode: Boolean = false,
    barContentColor: Color? = null,
    barExpandedContentColor: Color? = null,
    triggerMinHeight: Dp = DESKTOP_MIN_TARGET_SIZE,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val layout = LocalLinkpointLayout.current
    val performUiAudio = rememberUiAudioPerformer()
    val isSharpBevel = LookResolver.isSharpBevel(layout)
    val isBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL
    val menus = DesktopMenuId.entries
    var navState by remember { mutableStateOf(DesktopMenuNavigationState()) }
    val headerFocusRequesters = remember(menus.size) { List(menus.size) { FocusRequester() } }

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

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val result = DesktopMenuNavigationReducer.onKeyDown(
                    state = navState,
                    key = keyEvent.key,
                    floaters = desktopChrome.floaters,
                    canUndo = desktopChrome.canUndoBuild,
                    canRedo = desktopChrome.canRedoBuild,
                )
                if (result.consumed) {
                    val prevFocused = navState.focusedMenuIndex
                    navState = result.state
                    if (navState.openMenu == null && navState.focusedMenuIndex != prevFocused) {
                        val _ = runCatching { headerFocusRequesters[navState.focusedMenuIndex].requestFocus() }
                    }
                    val action = result.invokedAction
                    if (action != null) {
                        resolveDesktopMenuActionSound(
                            action = action,
                            floaters = desktopChrome.floaters,
                            isDesktopFloatersMode = isDesktopFloatersMode,
                        )?.let(performUiAudio)
                        dispatchAction(action)
                    } else {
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
                    fontSize = menuBarChrome.fontSize,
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
                    onClick = {
                        navState = if (isOpen) {
                            DesktopMenuNavigationReducer.closeMenu(navState, restoreFocus = true)
                        } else {
                            DesktopMenuNavigationReducer.openMenu(
                                menuIndex = index,
                                floaters = desktopChrome.floaters,
                                canUndo = desktopChrome.canUndoBuild,
                                canRedo = desktopChrome.canRedoBuild,
                            )
                        }
                    },
                    modifier = Modifier
                        .linkpointBringIntoViewOnFocus()
                        .testTag("desktop_menu_header_${menuId.testTagKey}"),
                )

                val items = remember(
                    menuId,
                    desktopChrome.floaters,
                    desktopChrome.canUndoBuild,
                    desktopChrome.canRedoBuild,
                ) {
                    buildDesktopMenuItems(
                        menuId = menuId,
                        floaters = desktopChrome.floaters,
                        canUndo = desktopChrome.canUndoBuild,
                        canRedo = desktopChrome.canRedoBuild,
                    )
                }
                ThemedDropdownMenu(
                    expanded = isOpen,
                    onDismissRequest = {
                        navState = DesktopMenuNavigationReducer.closeMenu(navState, restoreFocus = true)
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
                        .then(
                            if (isSharpBevel || look.flatOverlayChrome) {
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
                            val result = DesktopMenuNavigationReducer.onKeyDown(
                                state = navState,
                                key = keyEvent.key,
                                floaters = desktopChrome.floaters,
                                canUndo = desktopChrome.canUndoBuild,
                                canRedo = desktopChrome.canRedoBuild,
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
                                    dispatchAction(action)
                                } else {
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
                                onClick = {
                                    navState = DesktopMenuNavigationReducer.closeMenu(
                                        navState,
                                        restoreFocus = true,
                                    )
                                    item.action?.let(dispatchAction)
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
}

@Composable
internal fun DesktopMenuTelemetryStrip(
    state: ShellChromeState,
    barColors: DesktopBarForegroundColors? = null,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainer,
    stargateTelemetryLayout: DesktopMenuStargateTelemetryLayout? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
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
    Row(
        modifier = Modifier
            .testTag("desktop_menu_status_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (isStargateCommand) {
            val resolvedStargateLayout = stargateTelemetryLayout ?: DesktopMenuStargateTelemetryLayout(
                showChevronStrip = true,
                showReadout = true,
                stripWidth = DESKTOP_MENU_STARGATE_STRIP_WIDE_WIDTH,
                readoutMaxWidth = DESKTOP_MENU_STARGATE_READOUT_MAX_WIDTH,
            )
            val stargateColors = stargateTacticalColors(cs, surfaceBackground = surfaceBackground)
            val activeSector = StargateChevronSector.forDestination(state.selectedDestination)
            val sectorLabelUpper = stringResource(activeSector.labelRes).uppercase(Locale.getDefault())
            val destinationLabel = localizedTabLabel(
                destination = state.selectedDestination,
                casing = ShellTabLabelCasing.DEFAULT,
                useRailLabel = true,
            )
            if (resolvedStargateLayout.showChevronStrip) {
                StargateChevronStrip(
                    activeSector = activeSector,
                    destinationLabel = destinationLabel,
                    surfaceBackground = surfaceBackground,
                    modifier = Modifier
                        .width(resolvedStargateLayout.stripWidth)
                        .heightIn(min = 10.dp),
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
        Text(
            text = regionText,
            style = MaterialTheme.typography.labelSmall,
            color = regionColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 180.dp)
                .testTag("desktop_status_region"),
        )
        Text(
            text = fpsText,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
            color = secondaryTelemetryColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("desktop_status_fps"),
        )
        Text(
            text = clockLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
            color = secondaryTelemetryColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("desktop_status_clock"),
        )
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
    var chatDraft by rememberSaveable { mutableStateOf("") }
    var slashStatusAnnouncement by rememberSaveable { mutableStateOf("") }
    var slashErrorAnnouncement by rememberSaveable { mutableStateOf("") }
    val snackbarHostState = LocalSnackbarHostState.current
    val feedbackScope = rememberCoroutineScope()

    val submitNearbyChat: () -> Unit = {
        val trimmed = chatDraft.trim()
        if (trimmed.isNotEmpty()) {
            when (val result = desktop.onSendNearbyChat(trimmed)) {
                SlashCommandDispatchResult.Ignored -> Unit

                SlashCommandDispatchResult.ChatSent -> {
                    slashErrorAnnouncement = ""
                    if (result.clearInput) {
                        chatDraft = ""
                    }
                }

                is SlashCommandDispatchResult.Status -> {
                    slashErrorAnnouncement = ""
                    slashStatusAnnouncement = result.message
                    if (result.clearInput) {
                        chatDraft = ""
                    }
                    if (snackbarHostState != null) {
                        feedbackScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val _ = snackbarHostState.showSnackbar(result.message)
                        }
                    }
                }

                is SlashCommandDispatchResult.Error -> {
                    slashStatusAnnouncement = ""
                    slashErrorAnnouncement = result.message
                    if (result.clearInput) {
                        chatDraft = ""
                    }
                    if (snackbarHostState != null) {
                        feedbackScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val _ = snackbarHostState.showSnackbar(result.message)
                        }
                    }
                }
            }
        }
    }

    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val compactGap = (density.listSpacing / 2).coerceAtLeast(2.dp)
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isSharpBevel = LookResolver.isSharpBevel(state.layout)
    val isRoundedBevel = state.look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
    val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(
        desktopAdaptation = state.look.desktopAdaptation,
        isSharpBevel = isSharpBevel,
        isChamfer = state.layout.look.card == CardStyle.CHAMFER,
    )
    val dockHorizontalArrangement = when (taskbarChrome.dockAlignment) {
        DesktopDockAlignment.LEFT -> Arrangement.spacedBy(compactGap, Alignment.Start)
        DesktopDockAlignment.CENTER -> Arrangement.spacedBy(compactGap, Alignment.CenterHorizontally)
        DesktopDockAlignment.RIGHT -> Arrangement.spacedBy(compactGap, Alignment.End)
    }
    val isGlossTreatment = state.look.surfaceTreatment == SurfaceTreatment.GLOSS
    val isGloss = isGlossTreatment && glassEnabled
    val isFrosted = state.look.surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedGlass = isFrosted && glassEnabled
    val isAquaPorcelain = state.look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val isFloatingDock = isAquaPorcelain || isFrosted
    val isFrutigerAero = state.layout.navChrome == NavChrome.FRUTIGER_AERO
    val isWin95Classic = state.layout.navChrome == NavChrome.WIN95_CLASSIC
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val taskbarMinHeight = maxOf(DESKTOP_MIN_TARGET_SIZE, taskbarChrome.height)
    val barContainerColor = when {
        isSharpBevel -> cs.surface
        isGlossTreatment || isAquaPorcelain || useFrostedGlass -> cs.surfaceContainerHigh
        else -> cs.surfaceContainer
    }
    val stargateColors = if (isStargateCommand) {
        stargateTacticalColors(cs, surfaceBackground = barContainerColor)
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
    )
    val barBorder = if (isGloss || useFrostedGlass) {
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
    val dockShape = when {
        isFrosted -> RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS)
        isAquaPorcelain -> RoundedCornerShape(state.layout.cornerLarge)
        else -> RectangleShape
    }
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
    val taskbarShadowElevation = if (isAquaPorcelain) state.look.cardElevation else 0.dp
    val controlShape = when {
        isFrosted -> RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS)
        isAquaPorcelain -> LookResolver.buttonShapeFor(state.layout)
        else -> taskbarChrome.buttonShape
    }
    val quickChatShape = when {
        isFrosted -> RoundedCornerShape(DESKTOP_FROSTED_CAPSULE_RADIUS)
        isAquaPorcelain -> LookResolver.buttonShapeFor(state.layout)
        else -> taskbarChrome.quickChatShape
    }
    val taskbarSurfaceModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = taskbarMinHeight)
        .then(
            when {
                useFrostedGlass ->
                    Modifier
                        .shadow(chromeElevation, dockShape)
                        .themedLiquidGlass(
                            cornerRadius = DESKTOP_FROSTED_CAPSULE_RADIUS,
                            alpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                            refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                            tintOverride = barContainerColor,
                            rimWidth = chromeRuleWidth,
                        )
                        .clip(dockShape)
                        .consumeDesktopOverlayPointers()

                isFrosted -> Modifier.clip(dockShape).consumeDesktopOverlayPointers()

                isAquaPorcelain -> Modifier.macAquaPorcelainSurface(cornerRadius = state.layout.cornerLarge)

                else -> Modifier
            },
        )
        .testTag("desktop_taskbar")

    DesktopTaskbarFrame(
        isFloatingDock = isFloatingDock,
        dockShape = dockShape,
        containerColor = if (useFrostedGlass) Color.Transparent else barContainerColor,
        contentColor = barColors.primaryText,
        border = barBorder,
        shadowElevation = taskbarShadowElevation,
        modifier = outerDockModifier,
        surfaceModifier = taskbarSurfaceModifier,
    ) {
        FrostedBackdropScope(
            active = useFrostedGlass,
            containerTint = barContainerColor,
            rawContentColor = barColors.primaryText,
            glassAlpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
            refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (stargateColors != null) {
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = stargateColors.divider,
                        modifier = Modifier.testTag("desktop_taskbar_stargate_divider"),
                    )
                }
                BoxWithConstraints(
                    modifier = innerContentModifier,
                ) {
                    if (slashStatusAnnouncement.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .size(1.dp)
                                .linkpointPoliteStatus(slashStatusAnnouncement)
                                .testTag("desktop_taskbar_chat_status"),
                        )
                    }
                    if (slashErrorAnnouncement.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .size(1.dp)
                                .linkpointAssertiveAlert(slashErrorAnnouncement)
                                .testTag("desktop_taskbar_chat_error"),
                        )
                    }
                    val fontScale = currentEffectiveFontScale()
                    val widthCaps = resolveDesktopTaskbarWidthCaps(maxWidth, fontScale = fontScale)
                    val taskbarVerticalPadding = 2.dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = taskbarMinHeight)
                            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = taskbarVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        // Optional leading slot, Frutiger Aero Start orb, or Win95 Start button when Win95 Classic chrome is active
                        if (leadingContent != null) {
                            leadingContent()
                        } else if (isFrutigerAero) {
                            FrutigerAeroStartOrb(
                                selected = state.isDestinationActive(NavDestination.MORE),
                                glassEnabled = glassEnabled,
                                rimWidth = resolveShellRuleWidth(state.layout.borderWidth),
                                onClick = { state.onSelectDestination(NavDestination.MORE) },
                                size = DESKTOP_MIN_TARGET_SIZE,
                            )
                        } else if (isWin95Classic) {
                            val startSelected = if (state.isWide) {
                                state.isDestinationActive(NavDestination.MORE)
                            } else {
                                state.selectedDestination.compactSelection() == NavDestination.MORE
                            }
                            val startInteractionSource = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(RectangleShape)
                                    .background(cs.surface)
                                    .bevel3DFrame(sunken = startSelected)
                                    .shellTabFocusRing(startInteractionSource, RectangleShape)
                                    .audioClickable(
                                        interactionSource = startInteractionSource,
                                        indication = ripple(),
                                        role = Role.Button,
                                        sound = null,
                                        onClick = { state.onSelectDestination(NavDestination.MORE) },
                                    )
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                                    .testTag("win95_start_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp), // guardrail-allow-literal-spacing: tight micro-gap between Start icon and label
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Nav.TilesGrid,
                                    contentDescription = stringResource(R.string.shell_classic_start_menu),
                                    tint = cs.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = stringResource(R.string.shell_classic_start),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // 1. Inline Nearby Chat form (responsive width cap, 26dp minimum height, SAY submit)
                        CompositionLocalProvider(
                            LocalWorldInputController provides (LocalWorldInputController.current ?: state.host.worldInput),
                        ) {
                            DesktopInlineChatInput(
                                value = chatDraft,
                                onValueChange = { chatDraft = it },
                                onSubmit = submitNearbyChat,
                                minWidth = widthCaps.chatMinWidth,
                                maxWidth = widthCaps.chatMaxWidth,
                                height = DESKTOP_CHAT_INPUT_HEIGHT,
                                shape = quickChatShape,
                                submitFrameModifier = when {
                                    isSharpBevel -> Modifier.bevel3DFrame(
                                        sunken = false,
                                        doubleBevel = false,
                                        cornerRadius = 0.dp,
                                    )

                                    isRoundedBevel -> Modifier.roundedTactileBevel(
                                        cornerRadius = state.layout.cornerSmall,
                                        raised = true,
                                        drawRim = true,
                                        rimColor = cs.primary,
                                    )

                                    else -> Modifier
                                },
                            )
                        }

                        // 2. Open & minimized floater window pills
                        val isDesktopFloatersMode = state.splitMode == SplitCockpitMode.DESKTOP_FLOATERS
                        val openFloaters = remember(desktop.floaters) {
                            desktop.floaters.filter { it.isOpen }
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState())
                                .testTag("desktop_taskbar_floater_pills"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = dockHorizontalArrangement,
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
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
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
                                text = stringResource(R.string.shell_desktop_cam_hud),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = contentColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // 4. 8 default dock buttons from the 12-item CBTN palette
                        val dockScrollState = rememberScrollState()
                        val canScrollDockBackward by remember(dockScrollState) {
                            derivedStateOf { dockScrollState.canScrollBackward }
                        }
                        val canScrollDockForward by remember(dockScrollState) {
                            derivedStateOf { dockScrollState.canScrollForward }
                        }
                        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                        val dockOverflowChevronTint = resolveAdaptiveNavOverflowChevronTint(
                            colorScheme = cs,
                            look = look,
                            surfaceTreatment = state.look.surfaceTreatment,
                            fadeColor = barContainerColor,
                            glassEnabled = glassEnabled,
                        )
                        Box(
                            modifier = Modifier.widthIn(max = widthCaps.dockMaxWidth),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Row(
                                modifier = Modifier
                                    .desktopDockEdgeFadeMask(
                                        showStart = canScrollDockBackward,
                                        showEnd = canScrollDockForward,
                                    )
                                    .horizontalScroll(dockScrollState)
                                    .testTag("desktop_taskbar_dock_buttons"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = dockHorizontalArrangement,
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
                                            text = stringResource(btn.id.labelRes),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = look.monoFontFamily,
                                                fontSize = metadataFontSize(10.sp),
                                                lineHeight = metadataLineHeight(10.sp, 14.sp),
                                            ),
                                            fontWeight = if (btn.active) FontWeight.Bold else FontWeight.Medium,
                                            color = contentColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            if (canScrollDockBackward) {
                                Icon(
                                    imageVector = if (isRtl) LinkpointIcons.Nav.ChevronRight else LinkpointIcons.Nav.ChevronLeft,
                                    contentDescription = null,
                                    tint = dockOverflowChevronTint,
                                    modifier = Modifier
                                        .align(Alignment.CenterStart)
                                        .size(14.dp)
                                        .testTag("desktop_taskbar_dock_overflow_start"),
                                )
                            }
                            if (canScrollDockForward) {
                                Icon(
                                    imageVector = if (isRtl) LinkpointIcons.Nav.ChevronLeft else LinkpointIcons.Nav.ChevronRight,
                                    contentDescription = null,
                                    tint = dockOverflowChevronTint,
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .size(14.dp)
                                        .testTag("desktop_taskbar_dock_overflow_end"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopTaskbarFrame(
    isFloatingDock: Boolean,
    dockShape: Shape,
    containerColor: Color,
    contentColor: Color,
    border: BorderStroke?,
    shadowElevation: Dp,
    modifier: Modifier = Modifier,
    surfaceModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (isFloatingDock) {
        Box(modifier = modifier) {
            ThemedSurface(
                modifier = surfaceModifier,
                shape = dockShape,
                containerColor = containerColor,
                contentColor = contentColor,
                border = border,
                useDefaultBorder = false,
                tonalElevation = 0.dp,
                shadowElevation = shadowElevation,
                applySurfaceTreatment = false,
                content = content,
            )
        }
    } else {
        ThemedSurface(
            modifier = modifier.then(surfaceModifier),
            shape = dockShape,
            containerColor = containerColor,
            contentColor = contentColor,
            border = border,
            useDefaultBorder = false,
            tonalElevation = 0.dp,
            shadowElevation = shadowElevation,
            applySurfaceTreatment = true,
            content = content,
        )
    }
}

@Composable
private fun desktopTaskbarFloaterTitle(floater: DesktopFloaterEntry): String {
    val secondaryNumber = LpLayoutModel.inventoryInstanceNumber(floater.id)?.takeIf { it >= 2 }
    return if (secondaryNumber != null) {
        stringResource(R.string.inventory_window_numbered_title, secondaryNumber)
    } else {
        stringResource(floater.titleRes)
    }
}

private fun isDestinationBackedDesktopFloater(floaterId: String): Boolean = when (floaterId) {
    "chat",
    "radar",
    "map",
    "parcel",
    "objects",
    "friends",
    "inventory",
    "outfits",
    "transactions",
    "mute_list",
    -> true

    else -> false
}

internal fun shouldSuppressDesktopFloaterOpenSound(
    floaterId: String,
    isDesktopFloatersMode: Boolean,
): Boolean = !isDesktopFloatersMode && isDestinationBackedDesktopFloater(floaterId)

/**
 * Resolves the semantic [UiInteractionSound] for a taskbar window pill in [DesktopTaskbar].
 * Minimizing the focused pill emits [UiInteractionSound.DRAWER_CLOSE]; unfocused destination
 * pills stay silent only outside desktop floaters mode (where `onSelectDestination` emits
 * [UiInteractionSound.TAB_SWITCH]); restoring a minimized pill emits
 * [UiInteractionSound.DRAWER_OPEN]; and focusing an open unfocused pill emits
 * [UiInteractionSound.SELECTION_TICK].
 */
internal fun resolveDesktopFloaterPillSound(
    floater: DesktopFloaterEntry,
    isDesktopFloatersMode: Boolean,
): UiInteractionSound? = when {
    floater.isFocused -> UiInteractionSound.DRAWER_CLOSE
    shouldSuppressDesktopFloaterOpenSound(floater.id, isDesktopFloatersMode) -> null
    floater.isMinimized -> UiInteractionSound.DRAWER_OPEN
    else -> UiInteractionSound.SELECTION_TICK
}

/**
 * Shared classifier indicating whether [action] suppresses pre-transition click/toggle audio
 * because its downstream destination, world-tool effect, modal sheet, or mode-dependent `More`
 * subscreen already owns interface audio.
 */
internal fun shouldSuppressDesktopMenuActionSound(
    action: DesktopMenuAction,
    isDesktopFloatersMode: Boolean,
): Boolean = when (action) {
    DesktopMenuAction.OpenOutfits,
    DesktopMenuAction.ToggleWorldMap,
    DesktopMenuAction.OpenParcel,
    DesktopMenuAction.OpenCommandPalette,
    DesktopMenuAction.TakeSnapshot,
    DesktopMenuAction.OpenAo,
    DesktopMenuAction.OpenEnvironment,
    DesktopMenuAction.OpenVoice,
    DesktopMenuAction.ToggleBuildTools,
    DesktopMenuAction.BuildModeFocus,
    DesktopMenuAction.BuildModeMove,
    DesktopMenuAction.BuildModeRotate,
    DesktopMenuAction.BuildModeStretch,
    DesktopMenuAction.OpenScriptDebug,
    DesktopMenuAction.OpenAvatarHealth,
    DesktopMenuAction.OpenAppearance,
    DesktopMenuAction.UploadAsset,
    DesktopMenuAction.OpenAbout,
    DesktopMenuAction.OpenGestures,
    DesktopMenuAction.ShowKeyboardShortcuts,
    -> true

    DesktopMenuAction.OpenPreferences,
    DesktopMenuAction.OpenMyProfile,
    DesktopMenuAction.OpenPlaces,
    DesktopMenuAction.OpenAreaSearch,
    DesktopMenuAction.OpenDiagnostics,
    DesktopMenuAction.OpenCache,
    -> !isDesktopFloatersMode

    else -> false
}

/**
 * Resolves the [Modifier.audioToggleable] sound lambda for a View menu item in
 * [DesktopMenuButtonsRow]. Returns `null` when default `TOGGLE_ON` / `TOGGLE_OFF` cues should
 * play, and suppresses only the open cue when [shouldSuppressDesktopFloaterOpenSound] applies so
 * destination routing emits a single [UiInteractionSound.TAB_SWITCH].
 */
internal fun resolveDesktopMenuItemToggleSound(
    action: DesktopMenuAction?,
    isDesktopFloatersMode: Boolean,
): ((Boolean) -> UiInteractionSound?)? = when (action) {
    is DesktopMenuAction.ToggleFloater ->
        if (shouldSuppressDesktopFloaterOpenSound(action.floaterId, isDesktopFloatersMode)) {
            { nextValue ->
                if (nextValue) null else UiInteractionSound.TOGGLE_OFF
            }
        } else {
            null
        }

    else -> null
}

/**
 * Resolves the [Modifier.audioToggleable] sound lambda for a taskbar dock button in
 * [DesktopTaskbar] from [resolveDesktopDockAction]. Downstream-owned world-tool and destination
 * actions are suppressed via [shouldSuppressDesktopMenuActionSound]; stateful toggles (`FLY`,
 * `SIT`, `MINI`, `INV`, `RADAR`) use default `TOGGLE_ON` / `TOGGLE_OFF` cues (with mode-aware
 * open suppression for destination-backed floaters); and one-shot actions (`HOME`) emit
 * [UiInteractionSound.BUTTON_TAP].
 */
internal fun resolveDesktopDockButtonSound(
    buttonId: DesktopDockButtonId,
    isDesktopFloatersMode: Boolean,
): ((Boolean) -> UiInteractionSound?)? = when (val action = resolveDesktopDockAction(buttonId)) {
    is DesktopMenuAction.ToggleFloater ->
        resolveDesktopMenuItemToggleSound(
            action = action,
            isDesktopFloatersMode = isDesktopFloatersMode,
        )

    else -> when {
        shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode) -> { _ -> null }

        buttonId == DesktopDockButtonId.FLY ||
            buttonId == DesktopDockButtonId.SIT ||
            buttonId == DesktopDockButtonId.MINI -> null

        else -> { _ -> UiInteractionSound.BUTTON_TAP }
    }
}

/**
 * Resolves the pointer-click [UiInteractionSound] for a [DesktopDropdownMenuItemRow],
 * suppressing `BUTTON_TAP` when [shouldSuppressDesktopMenuActionSound] indicates that a
 * downstream destination, world-tool effect, modal, or `More` subscreen owns interface audio.
 */
internal fun resolveDesktopDropdownItemSound(
    action: DesktopMenuAction?,
    isDesktopFloatersMode: Boolean = false,
): UiInteractionSound? = when {
    action == null -> UiInteractionSound.BUTTON_TAP
    shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode) -> null
    else -> UiInteractionSound.BUTTON_TAP
}

/**
 * Resolves the semantic [UiInteractionSound] for a keyboard-invoked [DesktopMenuAction],
 * staying aligned with pointer deduplication rules via [shouldSuppressDesktopMenuActionSound]
 * so downstream destination, world-tool, modal, and `More` subscreen transitions do not
 * double-fire.
 */
internal fun resolveDesktopMenuActionSound(
    action: DesktopMenuAction,
    floaters: List<DesktopFloaterEntry>,
    isDesktopFloatersMode: Boolean,
): UiInteractionSound? = when (action) {
    is DesktopMenuAction.ToggleFloater -> {
        val isCurrentlyOpen = floaters
            .firstOrNull { it.id == action.floaterId }
            ?.isVisibleInViewMenu
            ?: false
        if (isCurrentlyOpen) {
            UiInteractionSound.TOGGLE_OFF
        } else if (shouldSuppressDesktopFloaterOpenSound(action.floaterId, isDesktopFloatersMode)) {
            null
        } else {
            UiInteractionSound.TOGGLE_ON
        }
    }

    else -> if (shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode)) {
        null
    } else {
        UiInteractionSound.BUTTON_TAP
    }
}

internal fun navigateForDesktopFloater(
    floaterId: String,
    host: ViewerHost,
    onSelectDestination: (NavDestination) -> Unit,
) {
    when (floaterId) {
        "chat" -> onSelectDestination(NavDestination.CHAT)

        "radar" -> onSelectDestination(NavDestination.RADAR)

        "map" -> onSelectDestination(NavDestination.MAP)

        "parcel" -> onSelectDestination(NavDestination.PARCEL)

        "objects" -> onSelectDestination(NavDestination.OBJECTS)

        "friends" -> onSelectDestination(NavDestination.FRIENDS)

        "inventory" -> onSelectDestination(NavDestination.INVENTORY)

        "outfits" -> onSelectDestination(NavDestination.OUTFITS)

        "transactions" -> onSelectDestination(NavDestination.TRANSACTIONS)

        "mute_list" -> onSelectDestination(NavDestination.MUTE_LIST)

        "profile" -> host.openOwnProfile()

        "teleport" -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PLACES")
        }

        "groups" -> {
            val _ = host.requestAppNavigation(tab = "PEOPLE")
        }

        "notices" -> {
            val _ = host.requestAppNavigation(tab = "PEOPLE")
        }

        "search" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "GRID_SEARCH")
        }

        "settings" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "SETTINGS")
        }

        "cache" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "CACHE")
        }

        "diagnostics" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "DIAGNOSTICS")
        }

        "offline_grid", "grid_console" -> {
            val _ = host.requestAppNavigation(tab = "MORE", moreScreen = "LOCAL_GRID")
        }
    }
}

internal fun openDesktopFloaterInWorkspace(
    floaterId: String,
    host: ViewerHost,
    onPinWorldDestination: () -> Unit,
) {
    onPinWorldDestination()
    val panel = host.layoutState.value.panels[floaterId]
    when {
        panel == null || !panel.open -> host.floatLayoutPanel(floaterId)
        panel.minimised -> host.unminimiseLayoutPanel(floaterId)
        else -> host.focusLayoutPanel(floaterId)
    }
}

internal fun toggleDesktopFloaterInWorkspace(
    floaterId: String,
    host: ViewerHost,
    isDesktopFloatersMode: Boolean,
    onPinWorldDestination: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
) {
    if (isDesktopFloatersMode) {
        onPinWorldDestination()
        val panel = host.layoutState.value.panels[floaterId]
        when {
            panel == null || !panel.open || panel.minimised -> host.floatLayoutPanel(floaterId)
            else -> host.closeLayoutPanel(floaterId)
        }
        return
    }
    val updated = host.layoutPackController.updateState { current ->
        val panel = current.panels[floaterId]
        when {
            panel == null || !panel.open -> LpLayoutModel.openPanel(current, floaterId)
            panel.minimised -> LpLayoutModel.openPanel(current, floaterId)
            else -> LpLayoutModel.closePanel(current, floaterId)
        }
    }
    val nextPanel = updated.panels[floaterId]
    if (nextPanel != null && nextPanel.open && !nextPanel.minimised) {
        host.focusLayoutPanel(floaterId)
        navigateForDesktopFloater(
            floaterId = floaterId,
            host = host,
            onSelectDestination = onSelectDestination,
        )
    }
}

internal fun clickDesktopFloaterPillInWorkspace(
    floaterId: String,
    host: ViewerHost,
    isDesktopFloatersMode: Boolean,
    onPinWorldDestination: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
) {
    val topFocusedId = resolveFocusedDesktopFloaterId(host.layoutState.value)
    if (isDesktopFloatersMode) {
        onPinWorldDestination()
        val panel = host.layoutState.value.panels[floaterId]
        when {
            panel == null || !panel.open -> {
                host.floatLayoutPanel(floaterId)
                if (LpLayoutModel.isInventoryPanelId(floaterId)) {
                    host.inventoryPaneCoordinator.markFocused(floaterId)
                }
            }

            panel.minimised -> {
                host.unminimiseLayoutPanel(floaterId)
                if (LpLayoutModel.isInventoryPanelId(floaterId)) {
                    host.inventoryPaneCoordinator.markFocused(floaterId)
                }
            }

            topFocusedId == floaterId -> host.minimiseLayoutPanel(floaterId)

            else -> {
                host.focusLayoutPanel(floaterId)
                if (LpLayoutModel.isInventoryPanelId(floaterId)) {
                    host.inventoryPaneCoordinator.markFocused(floaterId)
                }
            }
        }
        return
    }
    val updated = host.layoutPackController.updateState { current ->
        val panel = current.panels[floaterId]
        when {
            panel == null || !panel.open -> LpLayoutModel.openPanel(current, floaterId)
            panel.minimised -> LpLayoutModel.openPanel(current, floaterId)
            topFocusedId == floaterId -> LpLayoutModel.minimisePanel(current, floaterId)
            else -> current
        }
    }
    val nextPanel = updated.panels[floaterId]
    if (nextPanel != null && nextPanel.open && !nextPanel.minimised) {
        host.focusLayoutPanel(floaterId)
        if (LpLayoutModel.isInventoryPanelId(floaterId)) {
            host.inventoryPaneCoordinator.markFocused(floaterId)
        }
        navigateForDesktopFloater(
            floaterId = floaterId,
            host = host,
            onSelectDestination = onSelectDestination,
        )
    }
}

internal fun executeDesktopMenuAction(
    action: DesktopMenuAction,
    host: ViewerHost,
    session: ViewerSession,
    onOpenAppearance: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
    onToggleFloater: (String) -> Unit,
    onCycleWindowOrPane: (reverse: Boolean) -> Unit = {},
    isDesktopFloatersMode: Boolean = false,
    onOpenFloater: (String) -> Unit = { floaterId ->
        openDesktopFloaterInWorkspace(
            floaterId = floaterId,
            host = host,
            onPinWorldDestination = {},
        )
    },
    onOpenMoreModal: ((String?) -> Unit)? = null,
) {
    val isConnected = session.state.value == ConnectionState.CONNECTED
    fun openMoreSubscreen(moreScreen: String) {
        if (isDesktopFloatersMode && onOpenMoreModal != null) {
            onOpenMoreModal(moreScreen)
        } else {
            val _ = host.requestAppNavigation(
                tab = "MORE",
                moreScreen = moreScreen,
                preserveReturnDestination = true,
            )
        }
    }
    when (action) {
        DesktopMenuAction.UploadAsset -> openMoreSubscreen("ASSET_UPLOAD")

        DesktopMenuAction.TakeSnapshot -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PHOTOTOOLS")
        }

        DesktopMenuAction.OpenPreferences -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("settings")
            } else {
                val _ = host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "SETTINGS",
                    preserveReturnDestination = true,
                )
            }
        }

        DesktopMenuAction.OpenCommandPalette -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "COMMAND_PALETTE")
        }

        DesktopMenuAction.OpenAbout -> openMoreSubscreen("HELP_GRID_STATUS")

        DesktopMenuAction.OpenAppearance -> onOpenAppearance()

        DesktopMenuAction.Logout -> host.logout()

        DesktopMenuAction.Undo -> host.requestDesktopBuildCommand(DesktopBuildCommand.UNDO)

        DesktopMenuAction.Redo -> host.requestDesktopBuildCommand(DesktopBuildCommand.REDO)

        DesktopMenuAction.ToggleBuildTools -> host.requestDesktopBuildCommand(DesktopBuildCommand.TOGGLE_BUILD_TOOLS)

        DesktopMenuAction.BuildModeFocus -> host.requestDesktopBuildCommand(DesktopBuildCommand.MODE_FOCUS)

        DesktopMenuAction.BuildModeMove -> host.requestDesktopBuildCommand(DesktopBuildCommand.MODE_MOVE)

        DesktopMenuAction.BuildModeRotate -> host.requestDesktopBuildCommand(DesktopBuildCommand.MODE_ROTATE)

        DesktopMenuAction.BuildModeStretch -> host.requestDesktopBuildCommand(DesktopBuildCommand.MODE_STRETCH)

        DesktopMenuAction.OpenMyProfile -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("profile")
            } else {
                host.openOwnProfile()
            }
        }

        DesktopMenuAction.OpenOutfits -> onSelectDestination(NavDestination.OUTFITS)

        DesktopMenuAction.OpenAo -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "AO")
        }

        DesktopMenuAction.OpenGestures -> openMoreSubscreen("GESTURES")

        is DesktopMenuAction.ToggleFloater -> onToggleFloater(action.floaterId)

        DesktopMenuAction.TeleportHome -> {
            if (isConnected) {
                session.teleportHome()
            }
        }

        DesktopMenuAction.ToggleWorldMap -> onSelectDestination(NavDestination.MAP)

        DesktopMenuAction.ToggleMiniMap -> {
            val nextVisible = !host.miniMapState.value.visible
            host.setMiniMapVisible(nextVisible)
            if (nextVisible) {
                val _ = host.requestAppNavigation(tab = "WORLD")
            }
        }

        DesktopMenuAction.OpenPlaces -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("teleport")
            } else {
                val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PLACES")
            }
        }

        DesktopMenuAction.ToggleFly -> {
            if (isConnected) {
                session.setFlying(!session.isFlying.value)
            }
        }

        DesktopMenuAction.ToggleSit -> {
            if (isConnected) {
                if (session.isSeated.value || session.isGroundSitting.value) {
                    val _ = session.standUp()
                } else {
                    val _ = session.sitOnGround()
                }
            }
        }

        DesktopMenuAction.OpenEnvironment -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "EEP_EDITOR")
        }

        DesktopMenuAction.OpenParcel -> onSelectDestination(NavDestination.PARCEL)

        DesktopMenuAction.OpenVoice -> host.openVoiceCallUi()

        DesktopMenuAction.OpenScriptDebug -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "SCRIPT_DEBUG")
        }

        DesktopMenuAction.OpenAreaSearch -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("objects")
            } else {
                val _ = host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "AREA_SEARCH",
                    preserveReturnDestination = true,
                )
            }
        }

        DesktopMenuAction.ShowKeyboardShortcuts -> openMoreSubscreen("CONTROLS")

        DesktopMenuAction.OpenDiagnostics -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("diagnostics")
            } else {
                val _ = host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "DIAGNOSTICS",
                    preserveReturnDestination = true,
                )
            }
        }

        DesktopMenuAction.OpenAvatarHealth -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "AVATAR_HEALTH")
        }

        DesktopMenuAction.OpenCache -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("cache")
            } else {
                val _ = host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "CACHE",
                    preserveReturnDestination = true,
                )
            }
        }

        DesktopMenuAction.CycleWindowOrPaneForward -> onCycleWindowOrPane(false)

        DesktopMenuAction.CycleWindowOrPaneBackward -> onCycleWindowOrPane(true)
    }
}
