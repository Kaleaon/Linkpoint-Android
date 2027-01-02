package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpPackGeometry

/** The extra tokens a palette carries beyond Material's scheme. */
@Immutable
class LinkpointColors(
    val ok: Color,
    val warn: Color,
    val info: Color,
    val sky1: Color,
    val sky2: Color,
    val ground: Color,
    val ground2: Color,
    val badge: Color,
    val onBadge: Color,
    val onOk: Color = Color.Black,
    val onWarn: Color = Color.Black,
    val onInfo: Color = Color.Black,
    val isLight: Boolean = false,
    val overlayScrim: Color = Color.Black,
    val onOverlayScrim: Color = Color.White,
    val specularHighlight: Color = Color.White,
    val trackFill: Color = Color(0xFF0A0D10),
    val trackOutline: Color = Color(0xFF7A8B99),
    val hudScrim: Color = Color(0xFF0A0D10),
    val reticleHalo: Color = Color.Black,
    val mutedTabOnBackground: Color = Color(0xFF9EA8B3),
    val mutedOnSurface: Color = Color(0xFFB5BFC9),
    val metallic: MetallicEffect? = null,
    val shadows: ShadowEffect? = null,
    val shimmer: ShimmerEffect? = null,
) {
    fun copy(
        ok: Color = this.ok,
        warn: Color = this.warn,
        info: Color = this.info,
        sky1: Color = this.sky1,
        sky2: Color = this.sky2,
        ground: Color = this.ground,
        ground2: Color = this.ground2,
        badge: Color = this.badge,
        onBadge: Color = this.onBadge,
        onOk: Color = this.onOk,
        onWarn: Color = this.onWarn,
        onInfo: Color = this.onInfo,
        isLight: Boolean = this.isLight,
        overlayScrim: Color = this.overlayScrim,
        onOverlayScrim: Color = this.onOverlayScrim,
        specularHighlight: Color = this.specularHighlight,
        trackFill: Color = this.trackFill,
        trackOutline: Color = this.trackOutline,
        hudScrim: Color = this.hudScrim,
        reticleHalo: Color = this.reticleHalo,
        mutedTabOnBackground: Color = this.mutedTabOnBackground,
        mutedOnSurface: Color = this.mutedOnSurface,
        metallic: MetallicEffect? = this.metallic,
        shadows: ShadowEffect? = this.shadows,
        shimmer: ShimmerEffect? = this.shimmer,
    ): LinkpointColors = LinkpointColors(
        ok = ok,
        warn = warn,
        info = info,
        sky1 = sky1,
        sky2 = sky2,
        ground = ground,
        ground2 = ground2,
        badge = badge,
        onBadge = onBadge,
        onOk = onOk,
        onWarn = onWarn,
        onInfo = onInfo,
        isLight = isLight,
        overlayScrim = overlayScrim,
        onOverlayScrim = onOverlayScrim,
        specularHighlight = specularHighlight,
        trackFill = trackFill,
        trackOutline = trackOutline,
        hudScrim = hudScrim,
        reticleHalo = reticleHalo,
        mutedTabOnBackground = mutedTabOnBackground,
        mutedOnSurface = mutedOnSurface,
        metallic = metallic,
        shadows = shadows,
        shimmer = shimmer,
    )
}

val LocalLinkpoint = staticCompositionLocalOf {
    LinkpointColors(
        ok = Color.Green,
        warn = Color.Yellow,
        info = Color.Cyan,
        sky1 = Color.Blue,
        sky2 = Color.Blue,
        ground = Color.Gray,
        ground2 = Color.Black,
        badge = Color.Gray,
        onBadge = Color.Black,
    )
}

val LocalLinkpointLayout = staticCompositionLocalOf { LayoutPacks.DEFAULT }

/** Resolved [LpPackGeometry] for the active layout pack, memoized per layout key. */
val LocalLinkpointPackGeometry = staticCompositionLocalOf<LpPackGeometry> {
    LpLayoutModel.geometryFor(LayoutPacks.DEFAULT.key)
}

/** Active Material 3 [ColorScheme] mirrored for `CompositionLocalConsumerModifierNode` readers. */
val LocalLinkpointColorScheme = staticCompositionLocalOf<ColorScheme> { darkColorScheme() }

/** Active Material 3 [Shapes] mirrored for `CompositionLocalConsumerModifierNode` readers. */
val LocalLinkpointShapes = staticCompositionLocalOf<Shapes> { LayoutPacks.shapesFor(LayoutPacks.DEFAULT) }

/** Semantic resolved look tokens for the active palette × layout pack, memoized per pair. */
val LocalLinkpointLook = staticCompositionLocalOf { LookResolver.default() }

/** Resolved density and spacing tokens for the active layout pack, synchronized with [LocalLinkpointLook]. */
val LocalLinkpointDensity = staticCompositionLocalOf { LookResolver.default().densityTokens }

/** Resolved motion tokens for the active layout pack, power/hardware policy, and reduced-motion state. */
val LocalLinkpointMotion = staticCompositionLocalOf { MotionResolver.default() }

/** Typed runtime status of the Pip-Boy CRT scanline & phosphor vignette overlay. */
val LocalCrtStatus = staticCompositionLocalOf { CrtStatus.ON }

/** Whether the optional Pip-Boy CRT scanline & phosphor vignette overlay is active. */
val LocalCrtEffectsEnabled = staticCompositionLocalOf { true }

/** Whether Liquid Glass AGSL refractive shaders, frosted blur, and animated silk-wave effects are enabled. */
val LocalGlassEffectsEnabled = staticCompositionLocalOf { true }

/** Whether Android system high-contrast mode (or an explicit theme override) is active. */
val LocalHighContrastEnabled = staticCompositionLocalOf { false }

/**
 * Combines the ambient [LocalHighContrastEnabled] state with [look]'s high-contrast flag.
 */
fun resolveEffectiveHighContrast(
    localHighContrast: Boolean,
    look: ResolvedLook,
): Boolean = localHighContrast || look.highContrast

/**
 * Whether the current composition subtree is already hosted inside an active frosted glass
 * container (`ThemedDockedSheetSurface`, frosted `ThemedSurface`/`ThemedCard`, or an explicit
 * `themedLiquidGlass` card). Descendant surfaces read this to skip nested `liquidGlassSurface`
 * shader passes and render lightweight tonal inset containers instead.
 *
 * Must only be set to `true` when [LocalGlassEffectsEnabled] is `true` and the host actively
 * applies a frosted glass backdrop.
 */
val LocalFrostedBackdropHost = staticCompositionLocalOf { false }

/**
 * Active frosted glass composite backdrop envelope (`emptyList()` when outside a frosted host).
 *
 * Provided alongside [LocalFrostedBackdropHost] by frosted containers so descendant status badges,
 * cards, and milestone resolvers composite translucent fills against every worst-case backdrop stop
 * rather than only an opaque surface token. Reset to `emptyList()` whenever a subtree resets
 * [LocalFrostedBackdropHost] to `false`.
 */
val LocalFrostedCompositeEnvelope = staticCompositionLocalOf<List<Color>> { emptyList() }

/**
 * Whether the current composition subtree is already hosted inside an active Frutiger Aero
 * gloss container (such as a glossed `ThemedTabRow`). Descendant controls read this to enforce
 * single-pass Aero gloss ownership and render a non-gloss active tint/rim instead of stacking
 * a second `themedAeroGlossControl` pass.
 */
val LocalAeroGlossHost = staticCompositionLocalOf { false }

/**
 * Whether live API 31+ `RenderEffect` 2D Compose backdrop blur is allowed by [UiEffectsPolicy]
 * (`LocalGlassEffectsEnabled == true`, [DeviceHardwareTier.STANDARD], and
 * `UiEffectsState.powerOrThermalSuspended == false`).
 */
val LocalBackdropBlurEnabled = staticCompositionLocalOf { true }

/**
 * Reference-counted coordinator tracking active modal dialogs, bottom sheets, and Compose
 * overlays so underlying 2D Compose container layers can apply gated API 31+ backdrop blur
 * without touching or reading back `WorldSurfaceView`.
 */
@Stable
class BackdropBlurController {
    private var activeOverlayCount by mutableIntStateOf(0)

    val hasActiveOverlay: Boolean
        get() = activeOverlayCount > 0

    fun increment() {
        activeOverlayCount += 1
    }

    fun decrement() {
        activeOverlayCount = (activeOverlayCount - 1).coerceAtLeast(0)
    }
}

/** Shared [BackdropBlurController] provided by [LinkpointTheme] for 2D modal/overlay backdrops. */
val LocalBackdropBlurController = staticCompositionLocalOf<BackdropBlurController?> { null }

/** Whether continuous decorative animations (silk wave, EQ visualizer, skeleton shimmer) are allowed by power/tier policy. */
val LocalDecorativeMotionAllowed = staticCompositionLocalOf { true }

/** Whether the in-app semantic Large Type typography scale is active. */
val LocalLargeTypeEnabled = staticCompositionLocalOf { false }

/** Active color-vision deficiency (CVD) palette remapping mode. */
val LocalColorVisionMode = staticCompositionLocalOf { ColorVisionMode.OFF }

/** Whether Dyslexia Reading Mode (hyperlegible typeface + expanded spacing) is active. */
val LocalDyslexiaReadingModeEnabled = staticCompositionLocalOf { false }
