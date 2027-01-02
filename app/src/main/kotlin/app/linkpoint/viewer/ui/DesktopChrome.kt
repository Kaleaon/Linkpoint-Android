package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CrtStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalCrtStatus
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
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
    val isPipBoy = state.layout.navChrome == NavChrome.PIP_BOY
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
    } else if (isPipBoy) {
        val rawCrtStatus = LocalCrtStatus.current
        val crtEnabled = LocalCrtEffectsEnabled.current
        val baseCrtStatus = if (rawCrtStatus == CrtStatus.ON && !crtEnabled) CrtStatus.OFF else rawCrtStatus
        val shellCrtStatus = resolvePipBoyShellCrtStatus(
            baseStatus = baseCrtStatus,
            selectedDestination = state.selectedDestination,
        )
        Box(modifier = Modifier.fillMaxSize()) {
            scaffold()
            CrtScanlineOverlay(enabled = shellCrtStatus == CrtStatus.ON)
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
    isPressEditorial: Boolean = false,
    isMenuBar: Boolean = false,
): Color = when {
    showLcarsSweep -> colorScheme.background
    isPressEditorial -> if (isMenuBar) colorScheme.background else colorScheme.surface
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
