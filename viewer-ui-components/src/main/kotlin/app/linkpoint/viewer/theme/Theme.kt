package app.linkpoint.viewer.theme

import android.app.UiModeManager
import android.os.Build
import android.view.View
import android.view.ViewParent
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpPackGeometry
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import android.graphics.Color as AndroidColor

/**
 * Registers an active modal dialog, sheet, or Compose overlay with [LocalBackdropBlurController]
 * while composed, automatically decrementing on disposal.
 */
@Composable
fun RegisterBackdropBlurOverlay(enabled: Boolean = true) {
    val controller = LocalBackdropBlurController.current ?: return
    if (!enabled) return
    DisposableEffect(controller) {
        controller.increment()
        onDispose { controller.decrement() }
    }
}

/**
 * Clamps a custom metadata font [size] against the active pack's
 * [LpPackGeometry.minMetadataDp] floor when nonzero.
 */
@Composable
fun metadataFontSize(size: TextUnit): TextUnit = clampMetadataFontSize(size, LocalLinkpointPackGeometry.current.minMetadataDp)

/**
 * Scales a custom metadata [lineHeight] proportionally when [fontSize] is raised to the
 * active pack's [LpPackGeometry.minMetadataDp] floor.
 */
@Composable
fun metadataLineHeight(fontSize: TextUnit, lineHeight: TextUnit): TextUnit = clampMetadataLineHeight(fontSize, lineHeight, LocalLinkpointPackGeometry.current.minMetadataDp)

@Composable
@ReadOnlyComposable
fun currentEffectiveFontScale(
    largeTypeEnabled: Boolean = LocalLargeTypeEnabled.current,
): Float = effectiveFontScale(
    fontScale = LocalDensity.current.fontScale,
    largeTypeEnabled = largeTypeEnabled,
)

/**
 * Returns whether high-contrast rendering is active from either the ambient
 * [LocalHighContrastEnabled] composition local or the resolved [look] token set.
 */
@Composable
@ReadOnlyComposable
fun rememberEffectiveHighContrast(
    look: ResolvedLook = LocalLinkpointLook.current,
): Boolean = resolveEffectiveHighContrast(
    localHighContrast = LocalHighContrastEnabled.current,
    look = look,
)

private fun findDialogWindow(view: View): Window? {
    if (view is DialogWindowProvider) return view.window
    var current: ViewParent? = view.parent
    while (current != null) {
        if (current is DialogWindowProvider) return current.window
        current = current.parent
    }
    return null
}

fun systemBarStyleFor(isLightUi: Boolean): SystemBarStyle = if (isLightUi) {
    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
} else {
    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
}

/**
 * Configures transparent edge-to-edge system bars before Compose mounts so the initial frame
 * never draws default OS light/dark scrims. [LinkpointTheme] reconciles the final palette-driven
 * [SystemBarStyle] as soon as composition runs.
 */
fun ComponentActivity.enableTransparentEdgeToEdge() {
    val transparentBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
    enableEdgeToEdge(
        statusBarStyle = transparentBarStyle,
        navigationBarStyle = transparentBarStyle,
    )
    window.isNavigationBarContrastEnforced = false
}

/**
 * Synchronizes status and navigation bar icon contrast, display cutout mode, and system bar
 * contrast enforcement on the enclosing Compose [DialogWindowProvider] window (dialogs,
 * full-screen overlays, and Material 3 bottom sheets) with [LocalLinkpoint.current.isLight].
 *
 * Ensures dark icons remain legible in light palettes and custom light themes even when OS dark
 * mode is active, disables platform status/navigation bar contrast scrims, and extends dialog
 * windows into display cutouts across Android 10–14 (`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`
 * on API 29 and `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` on API 30+).
 */
@Composable
fun SyncDialogWindowSystemBars() {
    if (LocalInspectionMode.current) return
    val view = LocalView.current
    val isLightUi = LocalLinkpoint.current.isLight
    val uiMode = LocalConfiguration.current.uiMode
    DisposableEffect(view, isLightUi, uiMode) {
        val window = findDialogWindow(view)
        if (window != null) {
            configureDialogWindowSystemBars(
                window = window,
                view = view,
                isLightUi = isLightUi,
            )
        }
        onDispose {}
    }
}

fun configureDialogWindowSystemBars(
    window: Window,
    view: View,
    isLightUi: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
) {
    if (sdkInt < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        @Suppress("DEPRECATION") // Required on API 29-34; deprecated in API 35+.
        window.isStatusBarContrastEnforced = false
    }
    window.isNavigationBarContrastEnforced = false
    window.attributes = WindowManager.LayoutParams().apply {
        val _ = copyFrom(window.attributes)
        layoutInDisplayCutoutMode = if (
            sdkInt >= Build.VERSION_CODES.R &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
    WindowCompat.getInsetsController(window, view).apply {
        isAppearanceLightStatusBars = isLightUi
        isAppearanceLightNavigationBars = isLightUi
    }
}

private data class SavedDialogDimState(
    val hadDimBehind: Boolean,
    val dimAmount: Float,
)

private class DialogDimStateHolder(
    var saved: SavedDialogDimState? = null,
)

/**
 * Synchronizes Android's dialog window dimming (`FLAG_DIM_BEHIND` and `dimAmount`) with
 * [dimBehind]. When [dimBehind] is `false` (for Compose-scrimmed modals or non-scrimmed HUD
 * drawers such as [AdaptiveSheetArchetype.WORLD_HUD_DRAWER]), saves the window's initial dim
 * state once and clears `FLAG_DIM_BEHIND` and `dimAmount`. If [dimBehind] later returns to
 * `true` while the dialog stays open (for example during a tablet-to-phone dynamic resize),
 * restores the saved window dim state.
 */
@Composable
fun SyncDialogWindowDimBehind(dimBehind: Boolean) {
    if (LocalInspectionMode.current) return
    val view = LocalView.current
    val savedDimStateHolder = remember(view) { DialogDimStateHolder() }
    DisposableEffect(view, dimBehind) {
        val window = findDialogWindow(view)
        if (window != null) {
            if (!dimBehind) {
                if (savedDimStateHolder.saved == null) {
                    val attrs = window.attributes
                    savedDimStateHolder.saved = SavedDialogDimState(
                        hadDimBehind = (attrs.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
                        dimAmount = attrs.dimAmount,
                    )
                }
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setDimAmount(0f)
            } else {
                val saved = savedDimStateHolder.saved
                if (saved != null) {
                    savedDimStateHolder.saved = null
                    if (saved.hadDimBehind) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    }
                    window.setDimAmount(saved.dimAmount)
                }
            }
        }
        onDispose {}
    }
}

@Composable
fun rememberPlatformDynamicColorScheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
): ColorScheme? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return null
    }
    val context = LocalContext.current
    // Reading LocalConfiguration.current alongside live Android 12+ system color resources,
    // Android 14+ contrast level, and polarity-matched semantic primary token ensures
    // same-polarity wallpaper, tertiary accent, and runtime contrast updates refresh the
    // dynamic scheme, while unrelated configuration changes (e.g., rotation or keyboard)
    // with identical tokens and contrast reuse the cached ColorScheme without rebuilding.
    val uiMode = LocalConfiguration.current.uiMode
    val systemAccent1 = colorResource(android.R.color.system_accent1_500)
    val systemAccent2 = colorResource(android.R.color.system_accent2_500)
    val systemAccent3 = colorResource(android.R.color.system_accent3_500)
    val systemNeutral1 = colorResource(android.R.color.system_neutral1_500)
    val systemContrast = rememberSystemContrastLevel()
    val systemPrimary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        colorResource(
            if (darkTheme) {
                android.R.color.system_primary_dark
            } else {
                android.R.color.system_primary_light
            },
        )
    } else {
        Color.Unspecified
    }
    return remember(
        context,
        darkTheme,
        uiMode,
        systemAccent1,
        systemAccent2,
        systemAccent3,
        systemNeutral1,
        systemContrast,
        systemPrimary,
    ) {
        if (darkTheme) {
            dynamicDarkColorScheme(context)
        } else {
            dynamicLightColorScheme(context)
        }
    }
}

/**
 * Observes Android API 34+ [UiModeManager.getContrast] and recomposes when the user toggles
 * system contrast at runtime. Falls back safely to `0f` on older APIs or inspection/preview hosts.
 */
@Composable
fun rememberSystemContrastLevel(): Float {
    if (LocalInspectionMode.current || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        return 0f
    }
    val context = LocalContext.current
    var contrastLevel by remember(context) {
        mutableFloatStateOf(
            runCatching {
                val uiModeManager = context.getSystemService(UiModeManager::class.java)
                uiModeManager?.contrast ?: 0f
            }.getOrDefault(0f),
        )
    }
    DisposableEffect(context) {
        val uiModeManager = runCatching {
            context.getSystemService(UiModeManager::class.java)
        }.getOrNull()
        val listener = if (uiModeManager != null) {
            UiModeManager.ContrastChangeListener { contrast ->
                contrastLevel = contrast
            }
        } else {
            null
        }
        val registered = uiModeManager != null && listener != null && runCatching {
            uiModeManager.addContrastChangeListener(context.mainExecutor, listener)
        }.isSuccess
        // Sync once after registering in case system contrast changed between remember and effect.
        contrastLevel = runCatching { uiModeManager?.contrast ?: 0f }.getOrDefault(0f)
        onDispose {
            if (registered) {
                val _ = runCatching { uiModeManager.removeContrastChangeListener(listener) }
            }
        }
    }
    return contrastLevel
}

/**
 * Observes Android API 34+ [UiModeManager.getContrast] (`>= 0.5f`) and recomposes when the
 * user toggles system contrast at runtime. Falls back safely to `false` on older APIs or
 * inspection/preview hosts.
 */
@Composable
fun rememberSystemHighContrastEnabled(): Boolean = rememberSystemContrastLevel() >= 0.5f

@Composable
fun LinkpointTheme(
    palette: PaletteDef,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    customTheme: CustomTheme? = null,
    crtEffectsEnabled: Boolean = true,
    glassEffectsEnabled: Boolean = true,
    decorativeMotionAllowed: Boolean = true,
    largeTypeEnabled: Boolean = false,
    compactDensityEnabled: Boolean = false,
    uiEffectsState: UiEffectsState? = null,
    highContrastOverride: Boolean? = null,
    colorVisionMode: ColorVisionMode = ColorVisionMode.OFF,
    dyslexiaReadingModeEnabled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDarkTheme = isSystemInDarkTheme()
    val uiMode = LocalConfiguration.current.uiMode
    val systemHighContrast = rememberSystemHighContrastEnabled()
    val effectiveHighContrast = highContrastOverride ?: systemHighContrast
    val hasActiveCustomTheme = customTheme != null && customTheme.active && customTheme.colors.isNotEmpty()
    val useMaterialYouDynamic = palette.isDynamicPalette() && !hasActiveCustomTheme
    val rawDynamicScheme = if (palette.isDynamicPalette()) {
        rememberPlatformDynamicColorScheme(darkTheme = systemDarkTheme)
    } else {
        null
    }

    val resolvedBasePalette = remember(
        palette.key,
        palette.c,
        systemDarkTheme,
        hasActiveCustomTheme,
        rawDynamicScheme,
        layout.key,
        effectiveHighContrast,
        colorVisionMode,
    ) {
        if (!palette.isDynamicPalette()) {
            palette
        } else if (hasActiveCustomTheme && rawDynamicScheme != null) {
            val dynamicScheme = buildLinkpointColorScheme(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = layout,
                highContrast = effectiveHighContrast,
                colorVisionMode = colorVisionMode,
            )
            val dynamicExtra = buildLinkpointExtraColors(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = layout,
                scheme = dynamicScheme,
                highContrast = effectiveHighContrast,
                colorVisionMode = colorVisionMode,
            )
            CustomThemeCodec.paletteFromDynamicColors(
                scheme = dynamicScheme,
                extra = dynamicExtra,
                darkTheme = systemDarkTheme,
            )
        } else {
            Palettes.dynamicFallbackFor(darkTheme = systemDarkTheme)
        }
    }
    val effectivePalette = remember(resolvedBasePalette, customTheme) {
        CustomThemeCodec.mergeWithPalette(resolvedBasePalette, customTheme)
    }
    val scheme = remember(
        useMaterialYouDynamic,
        rawDynamicScheme,
        systemDarkTheme,
        effectivePalette,
        customTheme,
        layout.key,
        effectiveHighContrast,
        colorVisionMode,
    ) {
        if (useMaterialYouDynamic && rawDynamicScheme != null) {
            buildLinkpointColorScheme(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = layout,
                highContrast = effectiveHighContrast,
                colorVisionMode = colorVisionMode,
            )
        } else {
            buildLinkpointColorScheme(
                palette = effectivePalette,
                layout = layout,
                highContrast = effectiveHighContrast,
                colorVisionMode = colorVisionMode,
            )
        }
    }
    val extra = remember(
        useMaterialYouDynamic,
        rawDynamicScheme,
        systemDarkTheme,
        effectivePalette,
        customTheme,
        layout.key,
        scheme,
        effectiveHighContrast,
        colorVisionMode,
    ) {
        if (useMaterialYouDynamic && rawDynamicScheme != null) {
            buildLinkpointExtraColors(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = layout,
                scheme = scheme,
                highContrast = effectiveHighContrast,
                colorVisionMode = colorVisionMode,
            )
        } else {
            buildLinkpointExtraColors(
                palette = effectivePalette,
                layout = layout,
                scheme = scheme,
                highContrast = effectiveHighContrast,
                colorVisionMode = colorVisionMode,
            )
        }
    }
    val effectiveGlassEffectsEnabled = !effectiveHighContrast && if (uiEffectsState != null) {
        glassEffectsEnabled && uiEffectsState.glassEffectsEnabled
    } else {
        glassEffectsEnabled
    }
    val resolvedLook = remember(
        scheme,
        extra,
        effectivePalette.effects,
        effectivePalette.desktopAdaptation,
        layout.key,
        compactDensityEnabled,
        effectiveHighContrast,
        effectiveGlassEffectsEnabled,
    ) {
        LookResolver.resolve(
            layout = layout,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = effectivePalette.effects,
            paletteDesktopAdaptation = effectivePalette.desktopAdaptation,
            compactDensityEnabled = compactDensityEnabled,
            highContrast = effectiveHighContrast,
            glassEnabled = effectiveGlassEffectsEnabled,
        )
    }
    val reducedMotion = rememberReducedMotionEnabled()
    val crtStatus = resolveCrtStatus(
        crtEffectsEnabled = crtEffectsEnabled,
        crtPausedByPowerPolicy = uiEffectsState?.crtPausedByPowerPolicy ?: false,
        highContrast = effectiveHighContrast,
        reducedMotion = reducedMotion,
        crtPausedByReducedMotion = uiEffectsState?.crtPausedByReducedMotion ?: false,
        uiEffectsCrtEnabled = uiEffectsState?.crtEffectsEnabled,
    )
    val effectiveCrtEffectsEnabled = crtStatus == CrtStatus.ON
    val effectiveBackdropBlurEnabled = !effectiveHighContrast && if (uiEffectsState != null) {
        effectiveGlassEffectsEnabled && uiEffectsState.backdropBlurAllowed
    } else {
        effectiveGlassEffectsEnabled
    }
    val backdropBlurController = remember { BackdropBlurController() }
    val effectivePowerSuspended = uiEffectsState?.powerOrThermalSuspended ?: false
    val expressiveAllowed = if (uiEffectsState != null) {
        uiEffectsState.decorativeAnimationsEnabled && !effectivePowerSuspended && !reducedMotion
    } else {
        decorativeMotionAllowed && !reducedMotion
    }
    val resolvedMotion = remember(
        layout.motionProfile,
        reducedMotion,
        effectivePowerSuspended,
        expressiveAllowed,
    ) {
        MotionResolver.resolve(
            motionProfile = layout.motionProfile,
            reducedMotion = reducedMotion,
            powerOrThermalSuspended = effectivePowerSuspended,
            expressiveAllowed = expressiveAllowed,
        )
    }
    val packGeometry = remember(layout.key) { LpLayoutModel.geometryFor(layout.key) }
    val shapes = remember(layout.key) { LayoutPacks.shapesFor(layout) }
    val typography = remember(layout.key, largeTypeEnabled, dyslexiaReadingModeEnabled) {
        LayoutPacks.typographyFor(
            pack = layout,
            largeTypeEnabled = largeTypeEnabled,
            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
        )
    }

    val view = LocalView.current
    val activity = LocalActivity.current
    val isInInspection = LocalInspectionMode.current
    val isLightUi = extra.isLight
    if (!isInInspection) {
        DisposableEffect(view, activity, isLightUi, uiMode) {
            if (activity != null) {
                val barStyle = systemBarStyleFor(isLightUi)
                if (activity is ComponentActivity) {
                    activity.enableEdgeToEdge(
                        statusBarStyle = barStyle,
                        navigationBarStyle = barStyle,
                    )
                } else {
                    WindowCompat.getInsetsController(activity.window, view).apply {
                        isAppearanceLightStatusBars = isLightUi
                        isAppearanceLightNavigationBars = isLightUi
                    }
                }
                activity.window.isNavigationBarContrastEnforced = false
            }
            onDispose {}
        }
    }

    val focusIndication = remember { LinkpointFocusIndication() }

    CompositionLocalProvider(
        LocalLinkpoint provides extra,
        LocalLinkpointColorScheme provides scheme,
        LocalLinkpointShapes provides shapes,
        LocalLinkpointLayout provides layout,
        LocalLinkpointPackGeometry provides packGeometry,
        LocalLinkpointLook provides resolvedLook,
        LocalLinkpointDensity provides resolvedLook.densityTokens,
        LocalLinkpointMotion provides resolvedMotion,
        LocalFocusRingShape provides resolvedLook.tileShape,
        LocalCrtStatus provides crtStatus,
        LocalCrtEffectsEnabled provides effectiveCrtEffectsEnabled,
        LocalGlassEffectsEnabled provides effectiveGlassEffectsEnabled,
        LocalHighContrastEnabled provides effectiveHighContrast,
        LocalBackdropBlurEnabled provides effectiveBackdropBlurEnabled,
        LocalBackdropBlurController provides backdropBlurController,
        LocalDecorativeMotionAllowed provides decorativeMotionAllowed,
        LocalLargeTypeEnabled provides largeTypeEnabled,
        LocalColorVisionMode provides colorVisionMode,
        LocalDyslexiaReadingModeEnabled provides dyslexiaReadingModeEnabled,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = shapes,
            typography = typography,
        ) {
            CompositionLocalProvider(
                LocalIndication provides focusIndication,
                content = content,
            )
        }
    }
}
