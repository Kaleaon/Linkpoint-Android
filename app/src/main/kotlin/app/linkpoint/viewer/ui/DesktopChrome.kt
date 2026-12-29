package app.linkpoint.viewer.ui

import android.view.MotionEvent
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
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
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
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
import app.linkpoint.viewer.ui.components.LcarsPillCap
import app.linkpoint.viewer.ui.components.LcarsSweepBar
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.themedLiquidGlass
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
private val DESKTOP_FLOATER_PILLS_WIDE_RESERVE = 230.dp
private val DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT = 1200.dp
private val DESKTOP_TASKBAR_CAM_HUD_RESERVE = 120.dp
private val DESKTOP_TASKBAR_HORIZONTAL_OVERHEAD = 48.dp
private val DESKTOP_TASKBAR_WIDE_BREAKPOINT = 1024.dp
private val DESKTOP_CHAT_INPUT_FLOOR_WIDTH = 140.dp
private val DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH = 160.dp
private val DESKTOP_WIN95_START_BASE_WIDTH = 72.dp
private val DESKTOP_WIN95_START_TEXT_GROWTH_PER_SCALE = 44.dp

internal data class DesktopTaskbarWidthCaps(
    val chatMinWidth: Dp,
    val chatMaxWidth: Dp,
    val dockMaxWidth: Dp,
)

/**
 * Computes the horizontal taskbar width reserve required by an optional leading Start button,
 * Frutiger Aero Start orb, LCARS leading pill cap, or caller-supplied `leadingContent` slot
 * (including its trailing `Row` item spacing gap).
 */
internal fun resolveDesktopTaskbarLeadingControlReserve(
    hasCustomLeadingContent: Boolean,
    isFrutigerAero: Boolean,
    isWin95Classic: Boolean,
    fontScale: Float = 1f,
    itemSpacing: Dp = 0.dp,
    lcarsLeadingCapWidth: Dp = 0.dp,
): Dp {
    val gap = itemSpacing.coerceAtLeast(0.dp)
    val normalizedLcarsCapWidth = lcarsLeadingCapWidth.coerceAtLeast(0.dp)
    return when {
        hasCustomLeadingContent -> DESKTOP_MIN_TARGET_SIZE + gap

        isFrutigerAero -> DESKTOP_MIN_TARGET_SIZE + gap

        isWin95Classic ->
            DESKTOP_WIN95_START_BASE_WIDTH +
                ((fontScale - 1f).coerceAtLeast(0f) * DESKTOP_WIN95_START_TEXT_GROWTH_PER_SCALE.value).dp +
                gap

        normalizedLcarsCapWidth > 0.dp -> normalizedLcarsCapWidth + gap

        else -> 0.dp
    }
}

/**
 * Computes responsive width caps for the unweighted Nearby Chat form and dock buttons strip in
 * [DesktopTaskbar] so the weighted floater-pills strip always retains visible width while all
 * eight default dock buttons fit cleanly at `1024.dp` (including floating-margin themes such as
 * Mac Aqua whose inner width is `1000.dp`).
 *
 * When [leadingControlReserve] is positive (e.g. Win95 Start button, Frutiger Aero Start orb, or
 * custom `leadingContent`), it is deducted before computing `dockMaxWidth`, and any shortfall once
 * `dockMaxWidth` reaches its `160.dp` floor reduces `chatMaxWidth` down to the `140.dp` floor
 * before allowing the floater-pills reserve to drop below [DESKTOP_FLOATER_PILLS_MIN_WIDTH].
 */
internal fun resolveDesktopTaskbarWidthCaps(
    taskbarWidth: Dp,
    fontScale: Float = 1f,
    extraHorizontalInset: Dp = 0.dp,
    leadingControlReserve: Dp = 0.dp,
): DesktopTaskbarWidthCaps {
    val effectiveTaskbarWidth = (taskbarWidth - extraHorizontalInset.coerceAtLeast(0.dp)).coerceAtLeast(0.dp)
    val normalizedLeadingReserve = leadingControlReserve.coerceAtLeast(0.dp)
    val baseChatMinWidth = if (effectiveTaskbarWidth >= DESKTOP_TASKBAR_WIDE_BREAKPOINT) {
        DESKTOP_CHAT_INPUT_MIN_WIDTH
    } else {
        (effectiveTaskbarWidth * 0.24f).coerceIn(DESKTOP_CHAT_INPUT_FLOOR_WIDTH, DESKTOP_CHAT_INPUT_MIN_WIDTH)
    }
    val chatWidthRatio = DESKTOP_CHAT_INPUT_MIN_WIDTH.value / DESKTOP_TASKBAR_WIDE_BREAKPOINT.value
    val baseChatMaxWidth = (effectiveTaskbarWidth * chatWidthRatio)
        .coerceIn(DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH, DESKTOP_CHAT_INPUT_MAX_WIDTH)
    val floaterPillsReserve = when {
        effectiveTaskbarWidth >= DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT -> DESKTOP_FLOATER_PILLS_WIDE_RESERVE

        effectiveTaskbarWidth <= DESKTOP_TASKBAR_WIDE_BREAKPOINT -> DESKTOP_FLOATER_PILLS_MIN_WIDTH

        else -> {
            val fraction = (
                (effectiveTaskbarWidth - DESKTOP_TASKBAR_WIDE_BREAKPOINT).value /
                    (DESKTOP_TASKBAR_PILLS_WIDE_BREAKPOINT - DESKTOP_TASKBAR_WIDE_BREAKPOINT).value
                ).coerceIn(0f, 1f)
            DESKTOP_FLOATER_PILLS_MIN_WIDTH +
                (DESKTOP_FLOATER_PILLS_WIDE_RESERVE - DESKTOP_FLOATER_PILLS_MIN_WIDTH) * fraction
        }
    }
    val camHudReserve = DESKTOP_TASKBAR_CAM_HUD_RESERVE +
        ((fontScale - 1f).coerceAtLeast(0f) * 60f).dp
    val rawDockBudget = effectiveTaskbarWidth -
        normalizedLeadingReserve -
        baseChatMaxWidth -
        floaterPillsReserve -
        camHudReserve -
        DESKTOP_TASKBAR_HORIZONTAL_OVERHEAD
    val dockShortfall = if (normalizedLeadingReserve > 0.dp) {
        (DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH - rawDockBudget).coerceAtLeast(0.dp)
    } else {
        0.dp
    }
    val chatMaxWidth = (baseChatMaxWidth - dockShortfall).coerceAtLeast(DESKTOP_CHAT_INPUT_FLOOR_WIDTH)
    val chatMinWidth = baseChatMinWidth.coerceAtMost(chatMaxWidth)
    val dockMaxWidth = rawDockBudget.coerceAtLeast(DESKTOP_TASKBAR_DOCK_FLOOR_WIDTH)
    return DesktopTaskbarWidthCaps(
        chatMinWidth = chatMinWidth,
        chatMaxWidth = chatMaxWidth,
        dockMaxWidth = dockMaxWidth,
    )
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
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val showLcarsSweep = menuBarChrome.showElbowBar
    val triggerMinHeight = menuBarChrome.height.coerceAtLeast(DESKTOP_MIN_TARGET_SIZE)
    val barContainerColor = when {
        showLcarsSweep -> cs.background
        isGlossTreatment || useFrostedGlass -> cs.surfaceContainerHigh
        else -> cs.surfaceContainer
    }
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
        stargateTacticalColors(cs, surfaceBackground = barContainerColor)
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
    val barBorder = if (isGloss || useFrostedGlass || showLcarsSweep) {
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
                    useFlatWireframeChrome = useFlatWireframeOverflowChrome,
                )
                .horizontalScroll(menuScrollState)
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
        if (canScrollBackward) {
            Icon(
                imageVector = if (isRtl) LinkpointIcons.Nav.ChevronRight else LinkpointIcons.Nav.ChevronLeft,
                contentDescription = null,
                tint = overflowChevronTint,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .then(
                        if (useFlatWireframeOverflowChrome) {
                            Modifier
                                .padding(start = overflowRuleWidth)
                                .background(surfaceBackground.copy(alpha = 1f))
                        } else {
                            Modifier
                        },
                    )
                    .size(14.dp)
                    .testTag("desktop_menu_overflow_start"),
            )
        }
        if (canScrollForward) {
            Icon(
                imageVector = if (isRtl) LinkpointIcons.Nav.ChevronLeft else LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = overflowChevronTint,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .then(
                        if (useFlatWireframeOverflowChrome) {
                            Modifier
                                .padding(end = overflowRuleWidth)
                                .background(surfaceBackground.copy(alpha = 1f))
                        } else {
                            Modifier
                        },
                    )
                    .size(14.dp)
                    .testTag("desktop_menu_overflow_end"),
            )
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
    val isAquaPorcelain = state.look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val useMacAquaFloatingDock = state.look.usesMacAquaFloatingDock
    val isFloatingDock = useMacAquaFloatingDock || useFrostedCapsuleChrome
    val isFrutigerAero = state.layout.navChrome == NavChrome.FRUTIGER_AERO
    val isWin95Classic = state.layout.navChrome == NavChrome.WIN95_CLASSIC
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val showLcarsSweep = taskbarChrome.showElbowBar
    val lcarsLeadingCapWidth = if (showLcarsSweep && leadingContent == null && !isFrutigerAero && !isWin95Classic) {
        (taskbarChrome.elbowWidth * 0.67f)
            .coerceIn(look.lcars.sectionCapWidth, taskbarChrome.elbowWidth.coerceAtLeast(look.lcars.sectionCapWidth))
    } else {
        0.dp
    }
    val taskbarMinHeight = maxOf(DESKTOP_MIN_TARGET_SIZE, taskbarChrome.height)
    val barContainerColor = when {
        showLcarsSweep -> cs.background
        isSharpBevel -> cs.surface
        isGlossTreatment || isAquaPorcelain || useFrostedGlass -> cs.surfaceContainerHigh
        else -> cs.surfaceContainer
    }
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
        minTextContrast = state.look.textFloor,
    )
    val barBorder = if (isGloss || useFrostedGlass || showLcarsSweep) {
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
        useMacAquaFloatingDock -> state.look.cardElevation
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
    val taskbarSurfaceModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = taskbarMinHeight)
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
                        )
                        .clip(dockShape)
                        .then(if (useFrostedCapsuleChrome) Modifier.consumeDesktopOverlayPointers() else Modifier)

                useFrostedCapsuleChrome -> Modifier.consumeDesktopOverlayPointers()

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
        applySurfaceTreatment = !isFloatingDock && !useFrostedGlass,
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
                if (lcarsSweepColors != null) {
                    LcarsSweepBar(
                        height = 6.dp,
                        primaryColor = lcarsSweepColors.primarySweepColor,
                        secondaryColor = lcarsSweepColors.secondarySweepColor,
                        tertiaryColor = lcarsSweepColors.tertiarySweepColor,
                        endCapShape = taskbarChrome.titleCapShape,
                        modifier = Modifier.clearAndSetSemantics {
                            testTag = "desktop_taskbar_lcars_sweep_bar"
                        },
                    )
                }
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
                    DesktopTaskbarChatAnnouncements(chatController)
                    val fontScale = currentEffectiveFontScale()
                    val taskbarVerticalPadding = 2.dp
                    val baseTaskbarHorizontalPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding
                    val resolvedTaskbarHeight = maxOf(taskbarMinHeight, DESKTOP_MIN_TARGET_SIZE + taskbarVerticalPadding * 2)
                    val taskbarHorizontalPadding = LookResolver.resolveDesktopCapsuleBarHorizontalPadding(
                        layout = state.layout,
                        basePadding = baseTaskbarHorizontalPadding,
                        barHeight = resolvedTaskbarHeight,
                        verticalPadding = taskbarVerticalPadding,
                    )
                    val extraCapsuleHorizontalInset = (taskbarHorizontalPadding - baseTaskbarHorizontalPadding).coerceAtLeast(0.dp) * 2
                    val leadingControlReserve = resolveDesktopTaskbarLeadingControlReserve(
                        hasCustomLeadingContent = leadingContent != null,
                        isFrutigerAero = isFrutigerAero,
                        isWin95Classic = isWin95Classic,
                        fontScale = fontScale,
                        itemSpacing = density.listSpacing,
                        lcarsLeadingCapWidth = lcarsLeadingCapWidth,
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
                            .heightIn(min = taskbarMinHeight)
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
                                selected = state.isDestinationActive(NavDestination.MORE),
                                glassEnabled = isGloss,
                                rimWidth = resolveShellRuleWidth(state.layout.borderWidth),
                                onClick = { state.onSelectDestination(NavDestination.MORE) },
                                size = DESKTOP_MIN_TARGET_SIZE,
                                highContrast = state.look.highContrast,
                                minRimRatio = state.look.chromeFloor,
                            )
                        } else if (isWin95Classic) {
                            val startSelected = if (state.isWide) state.isDestinationActive(NavDestination.MORE) else state.navLayout.compactSelectionFor(state.selectedDestination) == NavDestination.MORE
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
                                    .background(cs.surface)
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
                                Icon(LinkpointIcons.Nav.TilesGrid, stringResource(R.string.shell_classic_start_menu), Modifier.size(14.dp), tint = cs.primary)
                                Text(
                                    text = stringResource(R.string.shell_classic_start),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else if (lcarsSweepColors != null && lcarsLeadingCapWidth > 0.dp) {
                            LcarsPillCap(
                                color = lcarsSweepColors.capColor,
                                width = lcarsLeadingCapWidth,
                                height = 24.dp,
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
                                onReturnFocusToViewport = desktop.onReturnFocusToViewport,
                                shape = quickChatShape,
                            )
                        }

                        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                        val useFlatWireframeOverflowChrome = look.usesFlatWireframeOverflowChrome()
                        val overflowRuleWidth = resolveShellRuleWidth(look.controlBorderWidth)
                        val overflowChevronTint = resolveAdaptiveNavOverflowChevronTint(
                            colorScheme = cs,
                            look = look,
                            surfaceTreatment = state.look.surfaceTreatment,
                            fadeColor = barContainerColor,
                            glassEnabled = glassEnabled,
                        )

                        // 2. Open & minimized floater window pills
                        val isDesktopFloatersMode = state.splitMode == SplitCockpitMode.DESKTOP_FLOATERS
                        val openFloaters = remember(desktop.floaters) { desktop.floaters.filter { it.isOpen } }
                        DesktopTaskbarOverflowStrip(
                            modifier = Modifier.weight(1f),
                            fillStripWidth = true,
                            horizontalArrangement = dockHorizontalArrangement,
                            isRtl = isRtl,
                            useFlatWireframeOverflowChrome = useFlatWireframeOverflowChrome,
                            dividerColor = cs.outline,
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
                        DesktopTaskbarOverflowStrip(
                            modifier = Modifier.widthIn(max = widthCaps.dockMaxWidth),
                            fillStripWidth = false,
                            horizontalArrangement = dockHorizontalArrangement,
                            isRtl = isRtl,
                            useFlatWireframeOverflowChrome = useFlatWireframeOverflowChrome,
                            dividerColor = cs.outline,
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
                    useFlatWireframeChrome = useFlatWireframeOverflowChrome,
                )
                .horizontalScroll(scrollState)
                .testTag(stripTestTag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = horizontalArrangement,
            content = content,
        )
        if (canScrollBackward) {
            Icon(
                imageVector = if (isRtl) LinkpointIcons.Nav.ChevronRight else LinkpointIcons.Nav.ChevronLeft,
                contentDescription = null,
                tint = chevronTint,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .then(
                        if (useFlatWireframeOverflowChrome) {
                            Modifier
                                .padding(start = ruleWidth)
                                .background(barContainerColor.copy(alpha = 1f))
                        } else {
                            Modifier
                        },
                    )
                    .size(14.dp)
                    .testTag(startChevronTestTag),
            )
        }
        if (canScrollForward) {
            Icon(
                imageVector = if (isRtl) LinkpointIcons.Nav.ChevronLeft else LinkpointIcons.Nav.ChevronRight,
                contentDescription = null,
                tint = chevronTint,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .then(
                        if (useFlatWireframeOverflowChrome) {
                            Modifier
                                .padding(end = ruleWidth)
                                .background(barContainerColor.copy(alpha = 1f))
                        } else {
                            Modifier
                        },
                    )
                    .size(14.dp)
                    .testTag(endChevronTestTag),
            )
        }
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
