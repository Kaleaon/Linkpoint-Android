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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import app.linkpoint.viewer.R
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpPackGeometry
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import android.graphics.Color as AndroidColor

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
)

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
internal val LocalLinkpointColorScheme = staticCompositionLocalOf<ColorScheme> { darkColorScheme() }

/** Active Material 3 [Shapes] mirrored for `CompositionLocalConsumerModifierNode` readers. */
internal val LocalLinkpointShapes = staticCompositionLocalOf<Shapes> { LayoutPacks.shapesFor(LayoutPacks.DEFAULT) }

/** Semantic resolved look tokens for the active palette × layout pack, memoized per pair. */
val LocalLinkpointLook = staticCompositionLocalOf { LookResolver.default() }

/** Resolved density and spacing tokens for the active layout pack, synchronized with [LocalLinkpointLook]. */
val LocalLinkpointDensity = staticCompositionLocalOf { LookResolver.default().densityTokens }

/** Resolved motion tokens for the active layout pack, power/hardware policy, and reduced-motion state. */
val LocalLinkpointMotion = staticCompositionLocalOf { MotionResolver.default() }

/** Whether the optional Pip-Boy CRT scanline & phosphor vignette overlay is active. */
val LocalCrtEffectsEnabled = staticCompositionLocalOf { true }

/** Whether Liquid Glass AGSL refractive shaders, frosted blur, and animated silk-wave effects are enabled. */
val LocalGlassEffectsEnabled = staticCompositionLocalOf { true }

/** Whether Android system high-contrast mode (or an explicit theme override) is active. */
val LocalHighContrastEnabled = staticCompositionLocalOf { false }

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
 * Resolves the primary foreground ink color for text/icons rendered inside a frosted glass host,
 * returning [ResolvedLook.liquidGlassForeground] when [isFrosted] is `true` and [fallback]
 * otherwise.
 */
internal fun resolveFrostedPrimaryInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
): Color = if (isFrosted) look.liquidGlassForeground else fallback

/**
 * Resolves the secondary foreground ink color for subtitles/metadata rendered inside a frosted
 * glass host, returning [ResolvedLook.liquidGlassSecondaryForeground] when [isFrosted] is `true`
 * and [fallback] otherwise.
 */
internal fun resolveFrostedSecondaryInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
): Color = if (isFrosted) look.liquidGlassSecondaryForeground else fallback

/**
 * Resolves an accent foreground ink color for emphasized titles/icons rendered inside a frosted
 * glass host, returning [ResolvedLook.liquidGlassAccentForeground] when [isFrosted] is `true`
 * and [fallback] otherwise. When a custom [preferred] accent differs from `colorScheme.primary`
 * and a [colorScheme] is supplied, validates it against the frosted card composite envelope via
 * [ColorContrast.ensureMinContrastAgainstAll].
 */
internal fun resolveFrostedAccentInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
    preferred: Color = Color.Unspecified,
    colorScheme: ColorScheme? = null,
    isLight: Boolean = false,
): Color {
    if (!isFrosted) return fallback
    if (preferred == Color.Unspecified || colorScheme == null || preferred == colorScheme.primary) {
        return look.liquidGlassAccentForeground
    }
    val baseTint = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val frostedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = baseTint,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    )
    val envelope = listOf(baseTint) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = frostedTint,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    )
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = preferred,
        backgrounds = envelope,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
}

/**
 * Returns a lightweight tonal inset fill for child tiles/cards nested inside an active frosted
 * glass host, keeping them visually distinguishable from the parent glass surface without
 * stacking a second shader pass or degrading WCAG AA text contrast.
 */
internal fun resolveFrostedInsetContainerColor(
    colorScheme: ColorScheme,
    isLight: Boolean,
): Color = colorScheme.surfaceContainerLowest.copy(alpha = if (isLight) 0.20f else 0.18f)

/**
 * Returns a single subtle hairline border for child tiles/cards nested inside an active frosted
 * glass host, avoiding a second rim shader while maintaining clear visual separation.
 */
internal fun resolveFrostedInsetBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): BorderStroke {
    val borderColor = if (look.liquidGlassRimBorder != Color.Unspecified) {
        look.liquidGlassRimBorder
    } else {
        colorScheme.outlineVariant
    }
    return look.borderStroke(color = borderColor.copy(alpha = 0.42f), width = 1.dp)
}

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

/**
 * Registers an active modal dialog, sheet, or Compose overlay with [LocalBackdropBlurController]
 * while composed, automatically decrementing on disposal.
 */
@Composable
internal fun RegisterBackdropBlurOverlay(enabled: Boolean = true) {
    val controller = LocalBackdropBlurController.current ?: return
    if (!enabled) return
    DisposableEffect(controller) {
        controller.increment()
        onDispose { controller.decrement() }
    }
}

/** Whether continuous decorative animations (silk wave, EQ visualizer, skeleton shimmer) are allowed by power/tier policy. */
val LocalDecorativeMotionAllowed = staticCompositionLocalOf { true }

/** Whether the in-app semantic Large Type typography scale is active. */
val LocalLargeTypeEnabled = staticCompositionLocalOf { false }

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

/** Minimum effective font scale floor applied to responsive layout guards when Large Type is active. */
const val LARGE_TYPE_FONT_SCALE_FLOOR: Float = 1.35f

/**
 * Scene-safe backdrop alpha for translucent 3D World HUD overlays (`surfaceContainer` fill).
 * Verified across all 128 canonical palette modes (64 palettes × standard/void) over worst-case
 * `#000000` and `#FFFFFF` 3D scenes to maintain >= 4.5:1 WCAG 2.1 AA text contrast for
 * [ColorScheme.onSurface], [ColorScheme.onSurfaceVariant], and [ColorScheme.primary].
 */
const val HUD_OVERLAY_SURFACE_ALPHA: Float = 0.95f

/**
 * Returns a look-aware, scene-safe HUD backdrop fill ([ColorScheme.surfaceContainerHigh] for
 * [CardStyle.TONAL] and [ColorScheme.surfaceContainer] for all other card styles) using
 * [ResolvedLook.hudOverlaySurfaceAlpha] with a minimum [HUD_OVERLAY_SURFACE_ALPHA] floor.
 * Resolves to opaque `1.0f` in Brutalist mode while preserving >= 4.5:1 WCAG 2.1 AA text
 * contrast over arbitrary 3D viewports across all 128 canonical palette modes.
 */
@JvmOverloads
fun ColorScheme.hudOverlaySurface(
    look: ResolvedLook,
    glassEnabled: Boolean = true,
): Color {
    if (!glassEnabled) {
        return if (look.look.card == CardStyle.TONAL) {
            surfaceContainerHigh.copy(alpha = 1f)
        } else {
            surfaceContainer.copy(alpha = 1f)
        }
    }
    val baseAlpha = look.hudOverlaySurfaceAlpha.coerceAtLeast(HUD_OVERLAY_SURFACE_ALPHA)
    if (look.look.card != CardStyle.TONAL) {
        return surfaceContainer.copy(alpha = baseAlpha)
    }
    var alpha = baseAlpha
    while (alpha < 1f) {
        val candidate = surfaceContainerHigh.copy(alpha = alpha)
        val overBlack = ColorContrast.compositeOver(candidate, Color.Black)
        val overWhite = ColorContrast.compositeOver(candidate, Color.White)
        val meetsContrast = ColorContrast.contrastRatio(onSurface, overBlack) >= ColorContrast.WCAG_AA_TEXT &&
            ColorContrast.contrastRatio(onSurface, overWhite) >= ColorContrast.WCAG_AA_TEXT &&
            ColorContrast.contrastRatio(onSurfaceVariant, overBlack) >= ColorContrast.WCAG_AA_TEXT &&
            ColorContrast.contrastRatio(onSurfaceVariant, overWhite) >= ColorContrast.WCAG_AA_TEXT &&
            ColorContrast.contrastRatio(primary, overBlack) >= ColorContrast.WCAG_AA_TEXT &&
            ColorContrast.contrastRatio(primary, overWhite) >= ColorContrast.WCAG_AA_TEXT
        if (meetsContrast) return candidate
        alpha = (alpha + 0.01f).coerceAtMost(1f)
    }
    return surfaceContainerHigh.copy(alpha = 1f)
}

/**
 * Returns a look-aware, scene-safe HUD backdrop fill using [baseColor] and
 * [ResolvedLook.hudOverlaySurfaceAlpha] with a minimum [HUD_OVERLAY_SURFACE_ALPHA] floor,
 * collapsing to opaque `1.0f` when [glassEnabled] is `false`.
 */
@JvmOverloads
fun ColorScheme.hudOverlaySurface(
    look: ResolvedLook,
    baseColor: Color,
    glassEnabled: Boolean = true,
): Color = baseColor.copy(
    alpha = if (!glassEnabled) {
        1f
    } else {
        look.hudOverlaySurfaceAlpha.coerceAtLeast(HUD_OVERLAY_SURFACE_ALPHA)
    },
)

/**
 * Returns a look-aware, scene-safe HUD backdrop fill for disabled floating 3D HUD controls
 * (defaults to [ColorScheme.surfaceContainerLow]), enforcing at least [HUD_OVERLAY_SURFACE_ALPHA]
 * (`0.95f`, or `1.0f` in Brutalist mode) so bright 3D viewports cannot wash out disabled labels
 * or icons while tonal surface step and muted border/foreground tokens convey the disabled state.
 */
fun ColorScheme.hudDisabledOverlaySurface(
    look: ResolvedLook,
    baseColor: Color = surfaceContainerLow,
    glassEnabled: Boolean = true,
): Color = hudOverlaySurface(look = look, baseColor = baseColor, glassEnabled = glassEnabled)

/**
 * Contrast-verified color tuple for recessed (secondary-focus) floating 3D HUD overlays
 * (e.g. camera/fly controls during expanded mini-chat, voice captions/chat bar during HUD
 * layout edit mode, or movement pad during active hardware input).
 *
 * Uses a lower tonal step ([ColorScheme.surfaceContainerLow]) at or above
 * [HUD_OVERLAY_SURFACE_ALPHA] (`0.95f`, or `1.0f` in Brutalist mode) paired with
 * WCAG 2.1 AA contrast-verified foreground (`>= 4.5:1`) and border (`>= 3.0:1`) tokens
 * over `#000000` and `#FFFFFF` 3D scenes instead of whole-container `Modifier.alpha` dimming.
 */
@Immutable
data class HudRecessedOverlayColors(
    val surface: Color,
    val content: Color,
    val secondaryContent: Color,
    val border: Color,
)

/**
 * Returns a look-aware, scene-safe HUD backdrop fill for recessed (secondary-focus) floating
 * 3D HUD overlays (defaults to [ColorScheme.surfaceContainerLow]), enforcing at least
 * [HUD_OVERLAY_SURFACE_ALPHA] (`0.95f`, or `1.0f` in Brutalist mode).
 */
fun ColorScheme.hudRecessedOverlaySurface(
    look: ResolvedLook,
    baseColor: Color = surfaceContainerLow,
): Color = hudOverlaySurface(look = look, baseColor = baseColor)

/**
 * Returns a contrast-verified foreground color (`>= 4.5:1` WCAG 2.1 AA, or `>= 7.0:1` when
 * [ResolvedLook.highContrast] is `true`) for recessed floating 3D HUD overlays over
 * [surfaceBackground] composited against `#000000` and `#FFFFFF` scenes.
 */
fun ColorScheme.hudRecessedOverlayContentColor(
    look: ResolvedLook,
    baseColor: Color = onSurfaceVariant,
    surfaceBackground: Color = hudRecessedOverlaySurface(look),
): Color {
    val backgrounds = if (surfaceBackground.alpha >= 1f) {
        listOf(surfaceBackground.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(surfaceBackground, Color.Black),
            ColorContrast.compositeOver(surfaceBackground, Color.White),
        )
    }
    val textFloor = if (look.highContrast) {
        LookResolver.HIGH_CONTRAST_TEXT_FLOOR
    } else {
        ColorContrast.WCAG_AA_TEXT
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = baseColor,
        backgrounds = backgrounds,
        minRatio = textFloor,
    )
}

/**
 * Returns a look-aware, contrast-verified border color (`>= 3.0:1` WCAG 2.1 AA chrome contrast,
 * or `>= 4.5:1` when [ResolvedLook.highContrast] is `true`) for recessed floating 3D HUD overlays
 * over [surfaceBackground] composited against `#000000` and `#FFFFFF` scenes. Resolves to `1.0f`
 * alpha in Brutalist and high-contrast modes and raises translucent alpha only as needed to
 * maintain composited contrast at or above the active floor.
 */
fun ColorScheme.hudRecessedOverlayBorderColor(
    look: ResolvedLook,
    baseColor: Color = outlineVariant,
    surfaceBackground: Color = hudRecessedOverlaySurface(look),
): Color {
    val backgrounds = if (surfaceBackground.alpha >= 1f) {
        listOf(surfaceBackground.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(surfaceBackground, Color.Black),
            ColorContrast.compositeOver(surfaceBackground, Color.White),
        )
    }
    val targetRatio = if (look.highContrast) {
        LookResolver.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_CHROME + 0.15
    }
    val clamped = ColorContrast.ensureMinContrastAgainstAll(
        fg = baseColor,
        backgrounds = backgrounds,
        minRatio = targetRatio,
    )
    var alpha = if (look.highContrast) 1f else look.hudOverlayBorderAlpha.coerceIn(0f, 1f)
    while (alpha < 1f) {
        val candidate = clamped.copy(alpha = alpha)
        if (backgrounds.all { bg -> ColorContrast.compositedContrastRatio(candidate, bg) >= targetRatio }) {
            return candidate
        }
        alpha = (alpha + 0.05f).coerceAtMost(1f)
    }
    return clamped.copy(alpha = 1f)
}

/**
 * Resolves the full [HudRecessedOverlayColors] tuple (recessed tonal surface, contrast-verified
 * primary/secondary foregrounds, and contrast-verified border) for secondary-focus 3D HUD overlays.
 */
fun ColorScheme.hudRecessedOverlayColors(
    look: ResolvedLook,
    baseSurface: Color = surfaceContainerLow,
    baseContent: Color = onSurfaceVariant,
    baseBorder: Color = outlineVariant,
): HudRecessedOverlayColors {
    val surface = hudRecessedOverlaySurface(look = look, baseColor = baseSurface)
    return HudRecessedOverlayColors(
        surface = surface,
        content = hudRecessedOverlayContentColor(
            look = look,
            baseColor = baseContent,
            surfaceBackground = surface,
        ),
        secondaryContent = hudRecessedOverlayContentColor(
            look = look,
            baseColor = onSurfaceVariant,
            surfaceBackground = surface,
        ),
        border = hudRecessedOverlayBorderColor(
            look = look,
            baseColor = baseBorder,
            surfaceBackground = surface,
        ),
    )
}

/**
 * Returns a look-aware, contrast-verified HUD overlay border color using
 * [ResolvedLook.hudOverlayBorderAlpha].
 *
 * Clamps [baseColor] via [ColorContrast.ensureMinContrastAgainstAll] against [surfaceBackground]
 * composited over worst-case `#000000` and `#FFFFFF` 3D viewport backdrops so the resolved border
 * achieves at least [ColorContrast.WCAG_AA_CHROME] (`3.0:1`, or `4.5:1` when
 * [ResolvedLook.highContrast] is `true`) while preserving hue identity. Escalates translucent
 * alpha upward toward `1.0f` only when [ColorContrast.compositedContrastRatio] falls below the
 * active target floor. Resolves to crisp opaque `1.0f` borders in Brutalist, Cyberpunk, wireframe
 * HUD packs, when [glassEnabled] is `false`, and when [ResolvedLook.highContrast] is `true`.
 */
fun ColorScheme.hudOverlayBorderColor(
    look: ResolvedLook,
    baseColor: Color = outlineVariant,
    minAlpha: Float = look.hudOverlayBorderAlpha,
    surfaceBackground: Color = Color.Unspecified,
    glassEnabled: Boolean = true,
): Color {
    val effectiveSurface = if (surfaceBackground == Color.Unspecified) {
        hudOverlaySurface(look, glassEnabled = glassEnabled)
    } else if (!glassEnabled) {
        surfaceBackground.copy(alpha = 1f)
    } else {
        surfaceBackground
    }
    val effectiveAlpha = if (!glassEnabled || look.highContrast) {
        1f
    } else {
        look.hudOverlayBorderAlpha.coerceAtLeast(minAlpha).coerceIn(0f, 1f)
    }
    val backgrounds = if (effectiveSurface.alpha >= 1f) {
        listOf(effectiveSurface.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(effectiveSurface, Color.Black),
            ColorContrast.compositeOver(effectiveSurface, Color.White),
        )
    }
    val targetRatio = if (look.highContrast) {
        LookResolver.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_CHROME
    }
    val clamped = ColorContrast.ensureMinContrastAgainstAll(
        fg = baseColor,
        backgrounds = backgrounds,
        minRatio = targetRatio,
    )
    var alpha = effectiveAlpha
    while (alpha < 1f) {
        val candidate = clamped.copy(alpha = alpha)
        if (backgrounds.all { bg -> ColorContrast.compositedContrastRatio(candidate, bg) >= targetRatio }) {
            return candidate
        }
        alpha = (alpha + 0.05f).coerceAtMost(1f)
    }
    return clamped.copy(alpha = 1f)
}

/**
 * Maximum translucent alpha permitted when tinting a surface with a `*Container` token.
 * Mid-alpha fills (`> 0.22f` and `< 1.0f`) composite into a luminance dead zone where neither
 * `on*Container` nor `onSurface`/`primary` meets WCAG 2.1 AA across all 128 palette modes.
 */
const val MAX_SUBTLE_CONTAINER_TINT_ALPHA: Float = 0.22f

/** Semantic container families backed by WCAG 2.1 AA contrast-verified pairs in [ColorScheme]. */
enum class ContainerTone {
    PRIMARY,
    SECONDARY,
    TERTIARY,
    ERROR,
}

/** Opaque container/content color pair verified at >= 4.5:1 WCAG 2.1 AA contrast. */
@Immutable
data class ContrastSafeContainerColors(
    val container: Color,
    val content: Color,
)

/**
 * Returns an opaque, WCAG 2.1 AA contrast-verified `(container, content)` pair for
 * high-emphasis surfaces (active shell tabs, alert banners, status cards, and badges).
 */
fun ColorScheme.opaqueContainerColors(tone: ContainerTone): ContrastSafeContainerColors = when (tone) {
    ContainerTone.PRIMARY -> ContrastSafeContainerColors(
        container = primaryContainer.copy(alpha = 1f),
        content = onPrimaryContainer.copy(alpha = 1f),
    )

    ContainerTone.SECONDARY -> ContrastSafeContainerColors(
        container = secondaryContainer.copy(alpha = 1f),
        content = onSecondaryContainer.copy(alpha = 1f),
    )

    ContainerTone.TERTIARY -> ContrastSafeContainerColors(
        container = tertiaryContainer.copy(alpha = 1f),
        content = onTertiaryContainer.copy(alpha = 1f),
    )

    ContainerTone.ERROR -> ContrastSafeContainerColors(
        container = errorContainer.copy(alpha = 1f),
        content = onErrorContainer.copy(alpha = 1f),
    )
}

/**
 * Returns a subtle translucent container tint capped at [MAX_SUBTLE_CONTAINER_TINT_ALPHA] (`0.22f`)
 * and verified via Porter-Duff SrcOver compositing over both [ColorScheme.surface] and
 * [ColorScheme.surfaceContainerHigh] to maintain >= 4.5:1 WCAG 2.1 AA contrast against
 * [ColorScheme.onSurface], [ColorScheme.onSurfaceVariant], [ColorScheme.primary], and the
 * tone-matching accent foreground ([ColorScheme.secondary], [ColorScheme.tertiary], or
 * [ColorScheme.error]).
 */
fun ColorScheme.subtleContainerTint(
    tone: ContainerTone,
    alpha: Float = MAX_SUBTLE_CONTAINER_TINT_ALPHA,
): Color {
    val baseContainer = when (tone) {
        ContainerTone.PRIMARY -> primaryContainer
        ContainerTone.SECONDARY -> secondaryContainer
        ContainerTone.TERTIARY -> tertiaryContainer
        ContainerTone.ERROR -> errorContainer
    }.copy(alpha = 1f)
    val cappedAlpha = alpha.coerceIn(0f, MAX_SUBTLE_CONTAINER_TINT_ALPHA)
    if (cappedAlpha <= 0f) return baseContainer.copy(alpha = 0f)

    val backdrops = listOf(surface, surfaceContainerHigh)
    val foregrounds = when (tone) {
        ContainerTone.PRIMARY -> listOf(onSurface, onSurfaceVariant, primary)
        ContainerTone.SECONDARY -> listOf(onSurface, onSurfaceVariant, primary, secondary)
        ContainerTone.TERTIARY -> listOf(onSurface, onSurfaceVariant, primary, tertiary)
        ContainerTone.ERROR -> listOf(onSurface, onSurfaceVariant, primary, error)
    }
    fun meetsAa(candidateAlpha: Float): Boolean {
        val tint = baseContainer.copy(alpha = candidateAlpha)
        for (bg in backdrops) {
            val composited = ColorContrast.compositeOver(tint, bg)
            for (fg in foregrounds) {
                if (ColorContrast.contrastRatio(fg, composited) < ColorContrast.WCAG_AA_TEXT) {
                    return false
                }
            }
        }
        return true
    }

    if (meetsAa(cappedAlpha)) {
        return baseContainer.copy(alpha = cappedAlpha)
    }

    var lo = 0f
    var hi = cappedAlpha
    repeat(10) {
        val mid = (lo + hi) * 0.5f
        if (meetsAa(mid)) lo = mid else hi = mid
    }
    return baseContainer.copy(alpha = lo)
}

/**
 * Default target translucent alpha for inactive inline transcript search highlights.
 * Clamped downward per palette via [ColorScheme.searchHighlightColors] so both
 * [ColorScheme.onSurface] and [ColorScheme.onSurfaceVariant] text maintain >= 4.5:1 WCAG 2.1 AA
 * contrast across all four chat surfaces.
 */
const val DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA: Float = 0.25f

/**
 * Minimum translucent alpha that still produces a visually discernible inactive search highlight
 * before falling back to an opaque contrast-verified container/content pair.
 */
const val MIN_VISIBLE_SEARCH_HIGHLIGHT_ALPHA: Float = 0.08f

/**
 * Contrast-verified color tokens for inline transcript search highlights.
 *
 * For inactive matches, [inactiveBackground] is normally a translucent tint derived from
 * [ColorScheme.secondary] with [inactiveForeground] set to [Color.Unspecified] so host text
 * colors (`onSurface`, `onSurfaceVariant`, or inline link color) stay intact at >= 4.5:1 WCAG 2.1 AA
 * contrast over `surface`, `surfaceContainerLow`, `surfaceContainer`, and `surfaceContainerHigh`.
 * When no visible translucent alpha meets 4.5:1, [inactiveBackground] and [inactiveForeground]
 * fall back to an opaque contrast-verified pair (`secondaryContainer` / `onSecondaryContainer`).
 */
@Immutable
data class SearchHighlightColors(
    val inactiveBackground: Color,
    val inactiveForeground: Color,
    val activeBackground: Color,
    val activeForeground: Color,
)

/**
 * Resolves pure-Kotlin WCAG 2.1 AA contrast-verified active and inactive inline search highlight
 * colors across [ColorScheme.surface], [ColorScheme.surfaceContainerLow],
 * [ColorScheme.surfaceContainer], and [ColorScheme.surfaceContainerHigh].
 */
fun ColorScheme.searchHighlightColors(
    targetInactiveAlpha: Float = DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA,
): SearchHighlightColors {
    val activeBg = secondary.copy(alpha = 1f)
    val activeFg = if (ColorContrast.contrastRatio(onSecondary, activeBg) >= ColorContrast.WCAG_AA_TEXT) {
        onSecondary.copy(alpha = 1f)
    } else {
        ColorContrast.bestOnColor(activeBg, onSecondary, onSurface, ColorContrast.WCAG_AA_TEXT)
    }

    val cappedAlpha = targetInactiveAlpha.coerceIn(0f, DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA)
    val backdrops = listOf(surface, surfaceContainerLow, surfaceContainer, surfaceContainerHigh)
    val foregrounds = listOf(onSurface, onSurfaceVariant)

    fun meetsAa(candidateAlpha: Float): Boolean {
        val tint = activeBg.copy(alpha = candidateAlpha)
        for (bg in backdrops) {
            val composited = ColorContrast.compositeOver(tint, bg)
            for (fg in foregrounds) {
                if (ColorContrast.contrastRatio(fg, composited) < ColorContrast.WCAG_AA_TEXT) {
                    return false
                }
            }
        }
        return true
    }

    val resolvedAlpha = when {
        cappedAlpha <= 0f -> 0f

        meetsAa(cappedAlpha) -> cappedAlpha

        else -> {
            var lo = 0f
            var hi = cappedAlpha
            repeat(10) {
                val mid = (lo + hi) * 0.5f
                if (meetsAa(mid)) lo = mid else hi = mid
            }
            lo
        }
    }

    val candidateTint = activeBg.copy(alpha = resolvedAlpha)
    return if (candidateTint.alpha >= MIN_VISIBLE_SEARCH_HIGHLIGHT_ALPHA && meetsAa(candidateTint.alpha)) {
        SearchHighlightColors(
            inactiveBackground = candidateTint,
            inactiveForeground = Color.Unspecified,
            activeBackground = activeBg,
            activeForeground = activeFg,
        )
    } else {
        val fallback = opaqueContainerColors(ContainerTone.SECONDARY)
        SearchHighlightColors(
            inactiveBackground = fallback.container,
            inactiveForeground = fallback.content,
            activeBackground = activeBg,
            activeForeground = activeFg,
        )
    }
}

/**
 * Returns the effective font scale for responsive layout guards (scrollable nav bars,
 * adaptive side rail widths, collapsed header actions), applying a [LARGE_TYPE_FONT_SCALE_FLOOR]
 * floor when [largeTypeEnabled] is active while preserving higher Android OS font scales.
 */
fun effectiveFontScale(fontScale: Float, largeTypeEnabled: Boolean): Float = if (largeTypeEnabled) {
    maxOf(fontScale, LARGE_TYPE_FONT_SCALE_FLOOR)
} else {
    fontScale
}

/**
 * Returns the effective font scale for responsive layout guards in the current composition,
 * combining [LocalDensity.current.fontScale] with [largeTypeEnabled] (defaulting to
 * [LocalLargeTypeEnabled.current]) via [effectiveFontScale].
 */
@Composable
@ReadOnlyComposable
fun currentEffectiveFontScale(
    largeTypeEnabled: Boolean = LocalLargeTypeEnabled.current,
): Float = effectiveFontScale(
    fontScale = LocalDensity.current.fontScale,
    largeTypeEnabled = largeTypeEnabled,
)

private fun PaletteDef.color(k: String) = Color(c.getValue(k))

private fun PaletteDef.optionalColor(k: String): Color? = c[k]?.let(::Color)

private fun resolveRawPrimary(
    palette: PaletteDef,
    forceVoid: Boolean,
    rawInk: Color,
): Color {
    val palettePri = palette.color("pri")
    if (!forceVoid || !palette.light) return palettePri
    val chroma = maxOf(palettePri.red, palettePri.green, palettePri.blue) -
        minOf(palettePri.red, palettePri.green, palettePri.blue)
    return if (chroma < 0.02f) rawInk else palettePri
}

private data class ResolvedThemeSurfaces(
    val forceVoid: Boolean,
    val effectiveLight: Boolean,
    val bg: Color,
    val surf: Color,
    val surf2: Color,
    val rawInk: Color,
    val rawInk2: Color,
    val surfLowest: Color,
    val surfLow: Color,
    val surfDefault: Color,
    val surfHigh: Color,
    val surfHighest: Color,
    val surfDim: Color,
    val surfBright: Color,
    val panelSurfaces: List<Color>,
    val textSurfaces: List<Color>,
    val borderSurfaces: List<Color>,
    val mutedSurfaces: List<Color>,
)

private fun clampHighContrastSurface(
    surface: Color,
    effectiveLight: Boolean,
    highContrast: Boolean,
): Color {
    if (!highContrast) return surface
    val anchor = if (effectiveLight) Color.Black else Color.White
    return if (ColorContrast.contrastRatio(anchor, surface) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
        surface
    } else {
        ColorContrast.ensureMinContrast(surface, anchor, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
    }
}

/**
 * Shared OLED Void surface and light-palette ink override constants applied when a layout pack
 * enables [LayoutPack.useVoidBackground] (such as LCARS and Metro). Used by both
 * [resolveThemeSurfaces] / [resolveDynamicThemeSurfaces] and
 * [CustomThemeCodec.auditCustomThemeContrast] so contrast auditing and Theme Studio indicators
 * match rendered colors.
 */
internal object OledVoidTokens {
    val BG = Color(0xFF000000)
    val SURF = Color(0xFF0E0E14)
    val SURF2 = Color(0xFF1A1A24)
    val LIGHT_INK = Color(0xFFF4F6FA)
    val LIGHT_INK2 = Color(0xFFC2C9D6)
    val SURF_LOW = ColorContrast.blend(BG, SURF, 0.55f)

    const val BG_HEX = "#000000"
    const val SURF_HEX = "#0E0E14"
    const val SURF2_HEX = "#1A1A24"
    const val LIGHT_INK_HEX = "#F4F6FA"
    const val LIGHT_INK2_HEX = "#C2C9D6"

    fun overrideHexForToken(tokenKey: String, isLightPalette: Boolean): String? = when (tokenKey) {
        "bg" -> BG_HEX
        "surf" -> SURF_HEX
        "surf2" -> SURF2_HEX
        "ink" -> if (isLightPalette) LIGHT_INK_HEX else null
        "ink2" -> if (isLightPalette) LIGHT_INK2_HEX else null
        else -> null
    }

    fun overrideColorForToken(tokenKey: String, isLightPalette: Boolean): Color? = when (tokenKey) {
        "bg" -> BG
        "surf" -> SURF
        "surf2" -> SURF2
        "ink" -> if (isLightPalette) LIGHT_INK else null
        "ink2" -> if (isLightPalette) LIGHT_INK2 else null
        else -> null
    }
}

private fun resolveThemeSurfaces(
    palette: PaletteDef,
    layout: LayoutPack,
    highContrast: Boolean = false,
): ResolvedThemeSurfaces {
    val forceVoid = layout.useVoidBackground
    val effectiveLight = palette.light && !forceVoid

    val bg = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.BG else palette.color("bg"),
        effectiveLight,
        highContrast,
    )
    val surf = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF else palette.color("surf"),
        effectiveLight,
        highContrast,
    )
    val surf2 = clampHighContrastSurface(
        if (forceVoid) {
            OledVoidTokens.SURF2
        } else {
            palette.surfaceContainerHigh?.let(::Color) ?: palette.color("surf2")
        },
        effectiveLight,
        highContrast,
    )

    val rawInk = if (forceVoid && palette.light) OledVoidTokens.LIGHT_INK else palette.color("ink")
    val rawInk2 = if (forceVoid && palette.light) OledVoidTokens.LIGHT_INK2 else palette.color("ink2")

    val panelSurfaces = listOf(bg, surf, surf2)
    val baseInk = ColorContrast.ensureMinContrastAgainstAll(rawInk, panelSurfaces, ColorContrast.WCAG_AA_TEXT)

    val surfLowest = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerLowest != null) {
            Color(palette.surfaceContainerLowest)
        } else if (effectiveLight) {
            Color.White
        } else {
            bg
        },
        effectiveLight,
        highContrast,
    )
    val surfLow = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerLow != null) {
            Color(palette.surfaceContainerLow)
        } else {
            ColorContrast.blend(bg, surf, 0.55f)
        },
        effectiveLight,
        highContrast,
    )
    val surfDefault = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainer != null) {
            Color(palette.surfaceContainer)
        } else {
            surf
        },
        effectiveLight,
        highContrast,
    )
    val surfHigh = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerHigh != null) {
            Color(palette.surfaceContainerHigh)
        } else {
            surf2
        },
        effectiveLight,
        highContrast,
    )
    val surfHighest = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceContainerHighest != null) {
            Color(palette.surfaceContainerHighest)
        } else if (effectiveLight) {
            ColorContrast.blend(surf2, baseInk, 0.08f)
        } else {
            ColorContrast.blend(surf2, baseInk, 0.10f)
        },
        effectiveLight,
        highContrast,
    )
    val surfDim = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceDim != null) {
            Color(palette.surfaceDim)
        } else if (effectiveLight) {
            ColorContrast.blend(bg, baseInk, 0.06f)
        } else {
            bg
        },
        effectiveLight,
        highContrast,
    )
    val surfBright = clampHighContrastSurface(
        if (!forceVoid && palette.surfaceBright != null) {
            Color(palette.surfaceBright)
        } else if (effectiveLight) {
            Color.White
        } else {
            surfHighest
        },
        effectiveLight,
        highContrast,
    )

    val textSurfaces = listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim)
    val borderSurfaces = if (highContrast) {
        listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim)
    } else {
        listOf(bg, surf, surf2, surfHighest, surfBright, surfDim)
    }
    val mutedSurfaces = listOf(bg, surf, surfLowest, surfLow, surfDefault, surf2, surfHighest, surfBright, surfDim)

    return ResolvedThemeSurfaces(
        forceVoid = forceVoid,
        effectiveLight = effectiveLight,
        bg = bg,
        surf = surf,
        surf2 = surf2,
        rawInk = rawInk,
        rawInk2 = rawInk2,
        surfLowest = surfLowest,
        surfLow = surfLow,
        surfDefault = surfDefault,
        surfHigh = surfHigh,
        surfHighest = surfHighest,
        surfDim = surfDim,
        surfBright = surfBright,
        panelSurfaces = panelSurfaces,
        textSurfaces = textSurfaces,
        borderSurfaces = borderSurfaces,
        mutedSurfaces = mutedSurfaces,
    )
}

/**
 * Pure, unit-testable Material 3 [ColorScheme] builder for any [PaletteDef] × [LayoutPack] pair.
 *
 * Maps every M3 tonal & semantic slot (preventing default M3 purple/gray bleed) and enforces
 * WCAG 2.1 contrast automatically via [ColorContrast] (design §7).
 */
fun buildLinkpointColorScheme(
    palette: PaletteDef,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    highContrast: Boolean = false,
): ColorScheme {
    val surfaces = resolveThemeSurfaces(palette, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val rawBg = surfaces.bg
    val rawSurf = surfaces.surf
    val rawSurf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveRawPrimary(palette, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val onPri = ColorContrast.bestOnColor(pri, palette.color("onpri"), ink, textFloor)

    val rawPriC = clampHighContrastSurface(
        if (forceVoid && palette.light) ColorContrast.blend(pri, rawBg, 0.72f) else palette.color("priC"),
        effectiveLight,
        highContrast,
    )
    val onPriC = ColorContrast.bestOnColor(rawPriC, palette.color("onpriC"), ink, textFloor)

    val sec = ColorContrast.ensureMinContrastAgainstAll(palette.color("sec"), textSurfaces, textFloor)
    val onSec = ColorContrast.bestOnColor(sec, palette.color("onsec"), ink, textFloor)

    val rawSecContainer = if (effectiveLight) {
        ColorContrast.blend(sec, rawSurf, 0.76f)
    } else {
        ColorContrast.blend(sec, rawSurf2, 0.65f)
    }
    val guardedSecContainer = if (ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, rawSecContainer, 0.60f)) < textFloor) {
        var candidate = rawSecContainer
        var step = 0.05f
        while (step <= 1.0f && ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, candidate, 0.60f)) < textFloor) {
            candidate = ColorContrast.blend(rawSecContainer, rawSurf, step)
            step += 0.05f
        }
        candidate
    } else {
        rawSecContainer
    }
    val secContainer = clampHighContrastSurface(guardedSecContainer, effectiveLight, highContrast)
    val onSecContainer = ColorContrast.bestOnColor(secContainer, ink, rawBg, textFloor)

    val tert = ColorContrast.ensureMinContrastAgainstAll(palette.color("sec2"), textSurfaces, textFloor)
    val onTert = ColorContrast.bestOnColor(tert, rawBg, ink, textFloor)

    val tertContainer = clampHighContrastSurface(
        if (effectiveLight) {
            ColorContrast.blend(tert, rawSurf, 0.78f)
        } else {
            ColorContrast.blend(tert, rawSurf2, 0.68f)
        },
        effectiveLight,
        highContrast,
    )
    val onTertContainer = ColorContrast.bestOnColor(tertContainer, ink, rawBg, textFloor)

    val clampedErr = ColorContrast.ensureMinContrastAgainstAll(palette.color("err"), textSurfaces, textFloor)
    val err = ColorContrast.ensureStatusDistinctFromAnchor(
        status = clampedErr,
        anchor = pri,
        backgrounds = textSurfaces,
        minRatio = textFloor,
    )
    val preferredOnErr = palette.optionalColor("onerr") ?: if (effectiveLight) Color.White else rawBg
    val onErr = ColorContrast.bestOnColor(err, preferredOnErr, ink, textFloor)
    val errContainer = clampHighContrastSurface(
        if (effectiveLight) {
            ColorContrast.blend(err, Color.White, 0.84f)
        } else {
            ColorContrast.blend(err, rawBg, 0.72f)
        },
        effectiveLight,
        highContrast,
    )
    val onErrContainer = ColorContrast.bestOnColor(errContainer, ink, err, textFloor)

    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, rawSurf2, 0.55f)
    } else {
        palette.color("outv")
    }
    val outv = ColorContrast.ensureMinContrastAgainstAll(rawOutv, surfaces.borderSurfaces, panelChromeFloor)

    // Decoupled from surfaceContainerHigh (rawSurf2) so recessed track/chip surfaces
    // never collapse to 1.00:1 against elevated panels.
    val surfVariant = if (effectiveLight) {
        ColorContrast.blend(rawSurf, Color.White, 0.45f)
    } else {
        ColorContrast.blend(rawBg, rawSurf, 0.45f)
    }

    val inverseSurface = ink
    val inverseOnSurface = ColorContrast.bestOnColor(inverseSurface, rawBg, rawSurf, textFloor)
    val inversePrimary = ColorContrast.ensureMinContrast(pri, inverseSurface, textFloor)

    val base = if (effectiveLight) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = pri,
        onPrimary = onPri,
        primaryContainer = rawPriC,
        onPrimaryContainer = onPriC,
        inversePrimary = inversePrimary,
        secondary = sec,
        onSecondary = onSec,
        secondaryContainer = secContainer,
        onSecondaryContainer = onSecContainer,
        tertiary = tert,
        onTertiary = onTert,
        tertiaryContainer = tertContainer,
        onTertiaryContainer = onTertContainer,
        background = rawBg,
        onBackground = ink,
        surface = rawSurf,
        onSurface = ink,
        surfaceVariant = surfVariant,
        onSurfaceVariant = ink2,
        surfaceTint = pri,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = err,
        onError = onErr,
        errorContainer = errContainer,
        onErrorContainer = onErrContainer,
        outline = ink2,
        outlineVariant = outv,
        scrim = Color.Black,
        surfaceBright = surfaces.surfBright,
        surfaceDim = surfaces.surfDim,
        surfaceContainerLowest = surfaces.surfLowest,
        surfaceContainerLow = surfaces.surfLow,
        surfaceContainer = surfaces.surfDefault,
        surfaceContainerHigh = surfaces.surfHigh,
        surfaceContainerHighest = surfaces.surfHighest,
    )
}

/**
 * Pure, unit-testable extra Linkpoint semantic tokens builder with automatic WCAG contrast.
 */
fun buildLinkpointExtraColors(
    palette: PaletteDef,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    scheme: ColorScheme? = null,
    highContrast: Boolean = false,
): LinkpointColors {
    val resolvedScheme = scheme ?: buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
    val surfaces = resolveThemeSurfaces(palette, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val bg = surfaces.bg
    val surf = surfaces.surf
    val surf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val panelSurfaces = surfaces.panelSurfaces
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val ok = ColorContrast.ensureMinContrastAgainstAll(palette.color("ok"), textSurfaces, textFloor)
    val clampedWarn = ColorContrast.ensureMinContrastAgainstAll(palette.color("warn"), textSurfaces, textFloor)
    val warn = ColorContrast.ensureStatusDistinctFromAnchor(
        status = clampedWarn,
        anchor = ok,
        backgrounds = textSurfaces,
        minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
        minRatio = textFloor,
    )
    val info = ColorContrast.ensureMinContrastAgainstAll(palette.color("info"), textSurfaces, textFloor)
    val badgeFloor = if (highContrast) textFloor else chromeFloor
    val badge = ColorContrast.ensureMinContrastAgainstAll(palette.color("bdg"), panelSurfaces, badgeFloor)
    val onBadge = ColorContrast.bestOnColor(badge, palette.color("onbdg"), ink, textFloor)
    val onOk = ColorContrast.bestOnColor(ok, palette.optionalColor("onok") ?: bg, ink, textFloor)
    val onWarn = ColorContrast.bestOnColor(warn, palette.optionalColor("onwarn") ?: bg, ink, textFloor)
    val onInfo = ColorContrast.bestOnColor(info, bg, ink, textFloor)
    val overlayScrim = if (effectiveLight) {
        ColorContrast.blend(ink, Color.Black, 0.65f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.55f)
    }
    val onOverlayScrim = ColorContrast.bestOnColor(
        overlayScrim,
        Color.White,
        ink,
        textFloor,
    )
    val specularHighlight = if (effectiveLight) {
        ColorContrast.blend(Color.White, ink, 0.18f)
    } else {
        ColorContrast.blend(ink, Color.White, 0.65f)
    }

    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15
    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveRawPrimary(palette, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, surf2, 0.55f)
    } else {
        palette.color("outv")
    }

    val trackFill = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.55f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.35f)
    }
    val hudScrim = if (effectiveLight) {
        ColorContrast.blend(bg, Color.White, 0.20f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.15f)
    }
    val trackOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawOutv,
        backgrounds = listOf(bg, surf, surf2, trackFill, hudScrim),
        minRatio = panelChromeFloor,
    )
    val reticleHalo = ColorContrast.bestOnColor(
        container = pri,
        preferred = if (ColorContrast.relativeLuminance(pri) > 0.25) Color.Black else Color.White,
        alternate = ink,
        minRatio = textFloor,
    )

    val mutedTabOnBackground = ColorContrast.ensureMinContrast(
        fg = ColorContrast.blend(ink, bg, 0.60f),
        bg = bg,
        minRatio = textFloor,
    )
    val subtleTintedSurfaces = ContainerTone.entries.flatMap { tone ->
        val tint = resolvedScheme.subtleContainerTint(tone)
        listOf(
            ColorContrast.compositeOver(tint, resolvedScheme.surface),
            ColorContrast.compositeOver(tint, resolvedScheme.surfaceContainerHigh),
        )
    }
    val mutedOnSurface = ColorContrast.ensureMinContrastAgainstAll(
        fg = palette.optionalColor("muted") ?: ColorContrast.blend(ink2, surf, 0.20f),
        backgrounds = surfaces.mutedSurfaces + subtleTintedSurfaces,
        minRatio = textFloor,
    )

    return LinkpointColors(
        ok = ok,
        warn = warn,
        info = info,
        sky1 = palette.color("sky1"),
        sky2 = palette.color("sky2"),
        ground = palette.color("gnd"),
        ground2 = palette.color("gnd2"),
        badge = badge,
        onBadge = onBadge,
        onOk = onOk,
        onWarn = onWarn,
        onInfo = onInfo,
        isLight = effectiveLight,
        overlayScrim = overlayScrim,
        onOverlayScrim = onOverlayScrim,
        specularHighlight = specularHighlight,
        trackFill = trackFill,
        trackOutline = trackOutline,
        hudScrim = hudScrim,
        reticleHalo = reticleHalo,
        mutedTabOnBackground = mutedTabOnBackground,
        mutedOnSurface = mutedOnSurface,
        metallic = palette.effects?.metallic?.takeIf { it.enabled },
    )
}

/** Returns true when Android 12+ (API 31+) Material You dynamic color APIs are available. */
fun isDynamicColorSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

private fun resolveDynamicRawPrimary(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    forceVoid: Boolean,
    rawInk: Color,
): Color {
    val dynamicPri = dynamicScheme.primary.copy(alpha = 1f)
    if (!forceVoid || !isLight) return dynamicPri
    val chroma = maxOf(dynamicPri.red, dynamicPri.green, dynamicPri.blue) -
        minOf(dynamicPri.red, dynamicPri.green, dynamicPri.blue)
    return if (chroma < 0.02f) rawInk else dynamicPri
}

private fun resolveDynamicThemeSurfaces(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack,
    highContrast: Boolean = false,
): ResolvedThemeSurfaces {
    val forceVoid = layout.useVoidBackground
    val effectiveLight = isLight && !forceVoid

    val bg = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.BG else dynamicScheme.background.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surf = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF else dynamicScheme.surface.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surf2 = clampHighContrastSurface(
        if (forceVoid) OledVoidTokens.SURF2 else dynamicScheme.surfaceContainerHigh.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )

    val rawInk = if (forceVoid && isLight) OledVoidTokens.LIGHT_INK else dynamicScheme.onSurface.copy(alpha = 1f)
    val rawInk2 = if (forceVoid && isLight) OledVoidTokens.LIGHT_INK2 else dynamicScheme.onSurfaceVariant.copy(alpha = 1f)

    val panelSurfaces = listOf(bg, surf, surf2)
    val baseInk = ColorContrast.ensureMinContrastAgainstAll(rawInk, panelSurfaces, ColorContrast.WCAG_AA_TEXT)

    val surfLowest = clampHighContrastSurface(
        if (forceVoid) bg else dynamicScheme.surfaceContainerLowest.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfLow = clampHighContrastSurface(
        if (forceVoid) ColorContrast.blend(bg, surf, 0.55f) else dynamicScheme.surfaceContainerLow.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfDefault = clampHighContrastSurface(
        if (forceVoid) surf else dynamicScheme.surfaceContainer.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfHigh = clampHighContrastSurface(
        if (forceVoid) surf2 else dynamicScheme.surfaceContainerHigh.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfHighest = clampHighContrastSurface(
        if (forceVoid) {
            ColorContrast.blend(surf2, baseInk, 0.10f)
        } else {
            dynamicScheme.surfaceContainerHighest.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val surfDim = clampHighContrastSurface(
        if (forceVoid) bg else dynamicScheme.surfaceDim.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )
    val surfBright = clampHighContrastSurface(
        if (forceVoid) surfHighest else dynamicScheme.surfaceBright.copy(alpha = 1f),
        effectiveLight,
        highContrast,
    )

    val textSurfaces = listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim)
    val borderSurfaces = if (highContrast) {
        listOf(bg, surf, surfDefault, surf2, surfHighest, surfBright, surfDim)
    } else {
        listOf(bg, surf, surf2, surfHighest, surfBright, surfDim)
    }
    val mutedSurfaces = listOf(bg, surf, surfLowest, surfLow, surfDefault, surf2, surfHighest, surfBright, surfDim)

    return ResolvedThemeSurfaces(
        forceVoid = forceVoid,
        effectiveLight = effectiveLight,
        bg = bg,
        surf = surf,
        surf2 = surf2,
        rawInk = rawInk,
        rawInk2 = rawInk2,
        surfLowest = surfLowest,
        surfLow = surfLow,
        surfDefault = surfDefault,
        surfHigh = surfHigh,
        surfHighest = surfHighest,
        surfDim = surfDim,
        surfBright = surfBright,
        panelSurfaces = panelSurfaces,
        textSurfaces = textSurfaces,
        borderSurfaces = borderSurfaces,
        mutedSurfaces = mutedSurfaces,
    )
}

/**
 * Pure, JVM-testable Material 3 [ColorScheme] builder that adapts an Android 12+ dynamic
 * [ColorScheme] (from `dynamicDarkColorScheme` / `dynamicLightColorScheme`) into Linkpoint's
 * WCAG 2.1 AA contrast-guarded pipeline and layout pack void-background rules.
 */
fun buildLinkpointColorScheme(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    highContrast: Boolean = false,
): ColorScheme {
    val surfaces = resolveDynamicThemeSurfaces(dynamicScheme, isLight, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val rawBg = surfaces.bg
    val rawSurf = surfaces.surf
    val rawSurf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveDynamicRawPrimary(dynamicScheme, isLight, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val onPri = ColorContrast.bestOnColor(
        pri,
        dynamicScheme.onPrimary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val rawPriC = clampHighContrastSurface(
        if (forceVoid && isLight) {
            ColorContrast.blend(pri, rawBg, 0.72f)
        } else {
            dynamicScheme.primaryContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onPriC = ColorContrast.bestOnColor(
        rawPriC,
        dynamicScheme.onPrimaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val sec = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.secondary.copy(alpha = 1f),
        textSurfaces,
        textFloor,
    )
    val onSec = ColorContrast.bestOnColor(
        sec,
        dynamicScheme.onSecondary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val rawSecContainer = if (forceVoid && isLight) {
        ColorContrast.blend(sec, rawSurf2, 0.65f)
    } else {
        dynamicScheme.secondaryContainer.copy(alpha = 1f)
    }
    val guardedSecContainer = if (ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, rawSecContainer, 0.60f)) < textFloor) {
        var candidate = rawSecContainer
        var step = 0.05f
        while (step <= 1.0f && ColorContrast.contrastRatio(ink, ColorContrast.blend(rawSurf, candidate, 0.60f)) < textFloor) {
            candidate = ColorContrast.blend(rawSecContainer, rawSurf, step)
            step += 0.05f
        }
        candidate
    } else {
        rawSecContainer
    }
    val secContainer = clampHighContrastSurface(guardedSecContainer, effectiveLight, highContrast)
    val onSecContainer = ColorContrast.bestOnColor(
        secContainer,
        dynamicScheme.onSecondaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val tert = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.tertiary.copy(alpha = 1f),
        textSurfaces,
        textFloor,
    )
    val onTert = ColorContrast.bestOnColor(
        tert,
        dynamicScheme.onTertiary.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val tertContainer = clampHighContrastSurface(
        if (forceVoid && isLight) {
            ColorContrast.blend(tert, rawSurf2, 0.68f)
        } else {
            dynamicScheme.tertiaryContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onTertContainer = ColorContrast.bestOnColor(
        tertContainer,
        dynamicScheme.onTertiaryContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val baseline = Palettes.dynamicFallbackFor(darkTheme = !effectiveLight)
    val clampedErr = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.error.copy(alpha = 1f),
        textSurfaces,
        textFloor,
    )
    val shiftedErr = ColorContrast.ensureStatusDistinctFromAnchor(
        status = clampedErr,
        anchor = pri,
        backgrounds = textSurfaces,
        minRatio = textFloor,
    )
    val err = if (
        ColorContrast.hueDistance(ColorContrast.toHsl(shiftedErr).h, ColorContrast.toHsl(pri).h) < ColorContrast.STATUS_ERR_PRIMARY_MIN_HUE_DEG &&
        ColorContrast.contrastRatio(shiftedErr, pri) < ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO
    ) {
        ColorContrast.ensureStatusDistinctFromAnchor(
            status = ColorContrast.ensureMinContrastAgainstAll(
                baseline.color("err"),
                textSurfaces,
                textFloor,
            ),
            anchor = pri,
            backgrounds = textSurfaces,
            minRatio = textFloor,
        )
    } else {
        shiftedErr
    }
    val onErr = ColorContrast.bestOnColor(
        err,
        dynamicScheme.onError.copy(alpha = 1f),
        ink,
        textFloor,
    )
    val errContainer = clampHighContrastSurface(
        if (forceVoid && isLight) {
            ColorContrast.blend(err, rawBg, 0.72f)
        } else {
            dynamicScheme.errorContainer.copy(alpha = 1f)
        },
        effectiveLight,
        highContrast,
    )
    val onErrContainer = ColorContrast.bestOnColor(
        errContainer,
        dynamicScheme.onErrorContainer.copy(alpha = 1f),
        ink,
        textFloor,
    )

    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, rawSurf2, 0.55f)
    } else {
        dynamicScheme.outlineVariant.copy(alpha = 1f)
    }
    val outv = ColorContrast.ensureMinContrastAgainstAll(rawOutv, surfaces.borderSurfaces, panelChromeFloor)

    val surfVariant = if (effectiveLight) {
        ColorContrast.blend(rawSurf, Color.White, 0.45f)
    } else {
        ColorContrast.blend(rawBg, rawSurf, 0.45f)
    }

    val inverseSurface = ink
    val inverseOnSurface = ColorContrast.bestOnColor(inverseSurface, rawBg, rawSurf, textFloor)
    val inversePrimary = ColorContrast.ensureMinContrast(pri, inverseSurface, textFloor)

    val base = if (effectiveLight) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = pri,
        onPrimary = onPri,
        primaryContainer = rawPriC,
        onPrimaryContainer = onPriC,
        inversePrimary = inversePrimary,
        secondary = sec,
        onSecondary = onSec,
        secondaryContainer = secContainer,
        onSecondaryContainer = onSecContainer,
        tertiary = tert,
        onTertiary = onTert,
        tertiaryContainer = tertContainer,
        onTertiaryContainer = onTertContainer,
        background = rawBg,
        onBackground = ink,
        surface = rawSurf,
        onSurface = ink,
        surfaceVariant = surfVariant,
        onSurfaceVariant = ink2,
        surfaceTint = pri,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = err,
        onError = onErr,
        errorContainer = errContainer,
        onErrorContainer = onErrContainer,
        outline = ink2,
        outlineVariant = outv,
        scrim = Color.Black,
        surfaceBright = surfaces.surfBright,
        surfaceDim = surfaces.surfDim,
        surfaceContainerLowest = surfaces.surfLowest,
        surfaceContainerLow = surfaces.surfLow,
        surfaceContainer = surfaces.surfDefault,
        surfaceContainerHigh = surfaces.surfHigh,
        surfaceContainerHighest = surfaces.surfHighest,
    )
}

/**
 * Pure, JVM-testable extra Linkpoint semantic tokens builder for an Android 12+ dynamic
 * [ColorScheme], deriving all custom tokens from [dynamicScheme] and the matching static
 * `material_design_dark` / `material_design` baseline with automatic WCAG 2.1 AA contrast.
 */
fun buildLinkpointExtraColors(
    dynamicScheme: ColorScheme,
    isLight: Boolean,
    layout: LayoutPack = LayoutPacks.DEFAULT,
    scheme: ColorScheme? = null,
    highContrast: Boolean = false,
): LinkpointColors {
    val resolvedScheme = scheme ?: buildLinkpointColorScheme(dynamicScheme, isLight, layout, highContrast = highContrast)
    val surfaces = resolveDynamicThemeSurfaces(dynamicScheme, isLight, layout, highContrast)
    val forceVoid = surfaces.forceVoid
    val effectiveLight = surfaces.effectiveLight
    val baseline = Palettes.dynamicFallbackFor(darkTheme = !effectiveLight)
    val bg = surfaces.bg
    val surf = surfaces.surf
    val surf2 = surfaces.surf2
    val rawInk = surfaces.rawInk
    val rawInk2 = surfaces.rawInk2
    val panelSurfaces = surfaces.panelSurfaces
    val textSurfaces = surfaces.textSurfaces
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)

    val ink = ColorContrast.ensureMinContrastAgainstAll(rawInk, textSurfaces, textFloor)
    val ink2 = ColorContrast.ensureMinContrastAgainstAll(rawInk2, textSurfaces, textFloor)

    val clampedOk = ColorContrast.ensureMinContrastAgainstAll(
        baseline.color("ok"),
        textSurfaces,
        textFloor,
    )
    val ok = ColorContrast.ensureStatusDistinctFromAnchor(
        status = clampedOk,
        anchor = resolvedScheme.error,
        backgrounds = textSurfaces,
        minHueDeg = ColorContrast.STATUS_OK_ERR_MIN_HUE_DEG,
        minRatio = textFloor,
    )
    val clampedWarn = ColorContrast.ensureMinContrastAgainstAll(
        baseline.color("warn"),
        textSurfaces,
        textFloor,
    )
    val warnAfterOk = ColorContrast.ensureStatusDistinctFromAnchor(
        status = clampedWarn,
        anchor = ok,
        backgrounds = textSurfaces,
        minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
        minRatio = textFloor,
    )
    val warn = ColorContrast.ensureStatusDistinctFromAnchor(
        status = warnAfterOk,
        anchor = resolvedScheme.error,
        backgrounds = textSurfaces,
        minHueDeg = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
        minRatio = textFloor,
    )
    val info = ColorContrast.ensureMinContrastAgainstAll(
        ColorContrast.blend(baseline.color("info"), dynamicScheme.primary.copy(alpha = 1f), 0.25f),
        textSurfaces,
        textFloor,
    )
    val badgeFloor = if (highContrast) textFloor else chromeFloor
    val badge = ColorContrast.ensureMinContrastAgainstAll(
        dynamicScheme.secondary.copy(alpha = 1f),
        panelSurfaces,
        badgeFloor,
    )
    val onBadge = ColorContrast.bestOnColor(
        badge,
        dynamicScheme.onSecondary.copy(alpha = 1f),
        ink,
        textFloor,
    )
    val onOk = ColorContrast.bestOnColor(ok, baseline.optionalColor("onok") ?: bg, ink, textFloor)
    val onWarn = ColorContrast.bestOnColor(warn, baseline.optionalColor("onwarn") ?: bg, ink, textFloor)
    val onInfo = ColorContrast.bestOnColor(info, bg, ink, textFloor)
    val overlayScrim = if (effectiveLight) {
        ColorContrast.blend(ink, Color.Black, 0.65f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.55f)
    }
    val onOverlayScrim = ColorContrast.bestOnColor(
        overlayScrim,
        Color.White,
        ink,
        textFloor,
    )
    val specularHighlight = if (effectiveLight) {
        ColorContrast.blend(Color.White, ink, 0.18f)
    } else {
        ColorContrast.blend(ink, Color.White, 0.65f)
    }

    val panelChromeFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else 3.15
    val pri = ColorContrast.ensureMinContrastAgainstAll(
        resolveDynamicRawPrimary(dynamicScheme, isLight, forceVoid, rawInk),
        textSurfaces,
        textFloor,
    )
    val rawOutv = if (forceVoid) {
        ColorContrast.blend(pri, surf2, 0.55f)
    } else {
        dynamicScheme.outlineVariant.copy(alpha = 1f)
    }

    val trackFill = if (effectiveLight) {
        ColorContrast.blend(surf, Color.White, 0.55f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.35f)
    }
    val hudScrim = if (effectiveLight) {
        ColorContrast.blend(bg, Color.White, 0.20f)
    } else {
        ColorContrast.blend(bg, Color.Black, 0.15f)
    }
    val trackOutline = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawOutv,
        backgrounds = listOf(bg, surf, surf2, trackFill, hudScrim),
        minRatio = panelChromeFloor,
    )
    val reticleHalo = ColorContrast.bestOnColor(
        container = pri,
        preferred = if (ColorContrast.relativeLuminance(pri) > 0.25) Color.Black else Color.White,
        alternate = ink,
        minRatio = textFloor,
    )

    val mutedTabOnBackground = ColorContrast.ensureMinContrast(
        fg = ColorContrast.blend(ink, bg, 0.60f),
        bg = bg,
        minRatio = textFloor,
    )
    val subtleTintedSurfaces = ContainerTone.entries.flatMap { tone ->
        val tint = resolvedScheme.subtleContainerTint(tone)
        listOf(
            ColorContrast.compositeOver(tint, resolvedScheme.surface),
            ColorContrast.compositeOver(tint, resolvedScheme.surfaceContainerHigh),
        )
    }
    val mutedOnSurface = ColorContrast.ensureMinContrastAgainstAll(
        fg = ColorContrast.blend(ink2, surf, 0.20f),
        backgrounds = surfaces.mutedSurfaces + subtleTintedSurfaces,
        minRatio = textFloor,
    )

    return LinkpointColors(
        ok = ok,
        warn = warn,
        info = info,
        sky1 = ColorContrast.blend(baseline.color("sky1"), dynamicScheme.primaryContainer.copy(alpha = 1f), 0.20f),
        sky2 = ColorContrast.blend(baseline.color("sky2"), dynamicScheme.secondaryContainer.copy(alpha = 1f), 0.20f),
        ground = ColorContrast.blend(baseline.color("gnd"), dynamicScheme.surfaceContainerLow.copy(alpha = 1f), 0.20f),
        ground2 = ColorContrast.blend(baseline.color("gnd2"), dynamicScheme.surfaceContainerHighest.copy(alpha = 1f), 0.20f),
        badge = badge,
        onBadge = onBadge,
        onOk = onOk,
        onWarn = onWarn,
        onInfo = onInfo,
        isLight = effectiveLight,
        overlayScrim = overlayScrim,
        onOverlayScrim = onOverlayScrim,
        specularHighlight = specularHighlight,
        trackFill = trackFill,
        trackOutline = trackOutline,
        hudScrim = hudScrim,
        reticleHalo = reticleHalo,
        mutedTabOnBackground = mutedTabOnBackground,
        mutedOnSurface = mutedOnSurface,
        metallic = null,
    )
}

private fun findDialogWindow(view: View): Window? {
    if (view is DialogWindowProvider) return view.window
    var current: ViewParent? = view.parent
    while (current != null) {
        if (current is DialogWindowProvider) return current.window
        current = current.parent
    }
    return null
}

internal fun systemBarStyleFor(isLightUi: Boolean): SystemBarStyle = if (isLightUi) {
    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
} else {
    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
}

/**
 * Configures transparent edge-to-edge system bars before Compose mounts so the initial frame
 * never draws default OS light/dark scrims. [LinkpointTheme] reconciles the final palette-driven
 * [SystemBarStyle] as soon as composition runs.
 */
internal fun ComponentActivity.enableTransparentEdgeToEdge() {
    val transparentBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
    enableEdgeToEdge(
        statusBarStyle = transparentBarStyle,
        navigationBarStyle = transparentBarStyle,
    )
    window.isNavigationBarContrastEnforced = false
}

/**
 * Re-resolves `android:windowBackground` after a handled configuration change.
 * MainActivity and BubbleChatActivity declare `uiMode` in `android:configChanges`,
 * so a system dark/light flip does not recreate them and the window background
 * resolved from the theme at creation (values/ vs values-night/ window_background)
 * would otherwise stay in the old mode behind the Compose UI. Reading the color
 * again here resolves it against the new configuration.
 */
internal fun ComponentActivity.refreshWindowBackgroundForConfigChange() {
    window.setBackgroundDrawable(
        getColor(R.color.window_background).toDrawable(),
    )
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

// The API 29 contrast-scrim control is deprecated at 35 but still needed on supported OS versions.
@Suppress("DEPRECATION")
internal fun configureDialogWindowSystemBars(
    window: Window,
    view: View,
    isLightUi: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
) {
    @Suppress("DEPRECATION") // Required on API 29-34; deprecated in API 35+.
    window.isStatusBarContrastEnforced = false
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

/**
 * Clears Android's dialog window dimming (`FLAG_DIM_BEHIND` and `dimAmount`) when [dimBehind] is
 * `false` so non-scrimmed HUD drawers (e.g., [AdaptiveSheetArchetype.WORLD_HUD_DRAWER]) leave the
 * live 3D viewport bright and un-dimmed.
 */
@Composable
internal fun SyncDialogWindowDimBehind(dimBehind: Boolean) {
    if (LocalInspectionMode.current || dimBehind) return
    val view = LocalView.current
    DisposableEffect(view, dimBehind) {
        val window = findDialogWindow(view)
        if (window != null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0f)
        }
        onDispose {}
    }
}

@Composable
internal fun rememberPlatformDynamicColorScheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
): ColorScheme? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return null
    }
    val context = LocalContext.current
    // Reading LocalConfiguration.current alongside live Android 12+ system color resources ensures
    // same-polarity wallpaper updates re-evaluate the tokens and refresh the dynamic scheme,
    // while unrelated configuration changes (e.g., rotation or keyboard) with identical tokens
    // reuse the cached ColorScheme without rebuilding.
    val uiMode = LocalConfiguration.current.uiMode
    val systemAccent1 = colorResource(android.R.color.system_accent1_500)
    val systemAccent2 = colorResource(android.R.color.system_accent2_500)
    val systemNeutral1 = colorResource(android.R.color.system_neutral1_500)
    return remember(context, darkTheme, uiMode, systemAccent1, systemAccent2, systemNeutral1) {
        if (darkTheme) {
            dynamicDarkColorScheme(context)
        } else {
            dynamicLightColorScheme(context)
        }
    }
}

/**
 * Observes Android API 34+ [UiModeManager.getContrast] (`>= 0.5f`) and recomposes when the
 * user toggles system contrast at runtime. Falls back safely to `false` on older APIs or
 * inspection/preview hosts.
 */
@Composable
internal fun rememberSystemHighContrastEnabled(): Boolean {
    if (LocalInspectionMode.current || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        return false
    }
    val context = LocalContext.current
    var highContrast by remember(context) {
        mutableStateOf(
            runCatching {
                val uiModeManager = context.getSystemService(UiModeManager::class.java)
                (uiModeManager?.contrast ?: 0f) >= 0.5f
            }.getOrDefault(false),
        )
    }
    DisposableEffect(context) {
        val uiModeManager = runCatching {
            context.getSystemService(UiModeManager::class.java)
        }.getOrNull()
        val listener = if (uiModeManager != null) {
            UiModeManager.ContrastChangeListener { contrast ->
                highContrast = contrast >= 0.5f
            }
        } else {
            null
        }
        val registered = uiModeManager != null && listener != null && runCatching {
            uiModeManager.addContrastChangeListener(context.mainExecutor, listener)
        }.isSuccess
        // Sync once after registering in case system contrast changed between remember and effect.
        highContrast = runCatching { (uiModeManager?.contrast ?: 0f) >= 0.5f }.getOrDefault(false)
        onDispose {
            if (registered) {
                val _ = runCatching { uiModeManager.removeContrastChangeListener(listener) }
            }
        }
    }
    return highContrast
}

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
    content: @Composable () -> Unit,
) {
    val systemDarkTheme = isSystemInDarkTheme()
    val uiMode = LocalConfiguration.current.uiMode
    val systemHighContrast = rememberSystemHighContrastEnabled()
    val effectiveHighContrast = highContrastOverride ?: systemHighContrast
    val hasActiveCustomTheme = customTheme != null && customTheme.active && customTheme.colors.isNotEmpty()
    val useMaterialYouDynamic = palette.isDynamicPalette() && !hasActiveCustomTheme

    val resolvedBasePalette = remember(palette.key, palette.c, systemDarkTheme) {
        if (palette.isDynamicPalette()) {
            Palettes.dynamicFallbackFor(darkTheme = systemDarkTheme)
        } else {
            palette
        }
    }
    val effectivePalette = remember(resolvedBasePalette.key, resolvedBasePalette.c, customTheme) {
        CustomThemeCodec.mergeWithPalette(resolvedBasePalette, customTheme)
    }
    val rawDynamicScheme = if (useMaterialYouDynamic) {
        rememberPlatformDynamicColorScheme(darkTheme = systemDarkTheme)
    } else {
        null
    }
    val scheme = remember(
        rawDynamicScheme,
        systemDarkTheme,
        effectivePalette.key,
        effectivePalette.c,
        customTheme,
        layout.key,
        effectiveHighContrast,
    ) {
        if (rawDynamicScheme != null) {
            buildLinkpointColorScheme(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = layout,
                highContrast = effectiveHighContrast,
            )
        } else {
            buildLinkpointColorScheme(effectivePalette, layout, highContrast = effectiveHighContrast)
        }
    }
    val extra = remember(
        rawDynamicScheme,
        systemDarkTheme,
        effectivePalette.key,
        effectivePalette.c,
        customTheme,
        layout.key,
        scheme,
        effectiveHighContrast,
    ) {
        if (rawDynamicScheme != null) {
            buildLinkpointExtraColors(
                dynamicScheme = rawDynamicScheme,
                isLight = !systemDarkTheme,
                layout = layout,
                scheme = scheme,
                highContrast = effectiveHighContrast,
            )
        } else {
            buildLinkpointExtraColors(
                palette = effectivePalette,
                layout = layout,
                scheme = scheme,
                highContrast = effectiveHighContrast,
            )
        }
    }
    val resolvedLook = remember(
        scheme,
        extra,
        effectivePalette.effects,
        effectivePalette.desktopAdaptation,
        layout.key,
        compactDensityEnabled,
        effectiveHighContrast,
    ) {
        LookResolver.resolve(
            layout = layout,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = effectivePalette.effects,
            paletteDesktopAdaptation = effectivePalette.desktopAdaptation,
            compactDensityEnabled = compactDensityEnabled,
            highContrast = effectiveHighContrast,
        )
    }
    val effectiveCrtEffectsEnabled = !effectiveHighContrast && if (uiEffectsState != null) {
        crtEffectsEnabled && uiEffectsState.crtEffectsEnabled
    } else {
        crtEffectsEnabled
    }
    val effectiveGlassEffectsEnabled = !effectiveHighContrast && if (uiEffectsState != null) {
        glassEffectsEnabled && uiEffectsState.glassEffectsEnabled
    } else {
        glassEffectsEnabled
    }
    val effectiveBackdropBlurEnabled = !effectiveHighContrast && if (uiEffectsState != null) {
        effectiveGlassEffectsEnabled && uiEffectsState.backdropBlurAllowed
    } else {
        effectiveGlassEffectsEnabled
    }
    val backdropBlurController = remember { BackdropBlurController() }
    val reducedMotion = rememberReducedMotionEnabled()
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
    val typography = remember(layout.key, largeTypeEnabled) { LayoutPacks.typographyFor(layout, largeTypeEnabled) }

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
        LocalCrtEffectsEnabled provides effectiveCrtEffectsEnabled,
        LocalGlassEffectsEnabled provides effectiveGlassEffectsEnabled,
        LocalHighContrastEnabled provides effectiveHighContrast,
        LocalBackdropBlurEnabled provides effectiveBackdropBlurEnabled,
        LocalBackdropBlurController provides backdropBlurController,
        LocalDecorativeMotionAllowed provides decorativeMotionAllowed,
        LocalLargeTypeEnabled provides largeTypeEnabled,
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

/** Default primary focus ring stroke width (WCAG 2.2 SC 2.4.13 / Linkpoint layout standard). */
val DEFAULT_FOCUS_RING_WIDTH: Dp = 2.dp

/** Default contrasting separation halo width on each side of the primary focus ring. */
val DEFAULT_FOCUS_HALO_WIDTH: Dp = 1.dp

/**
 * Per-control shape override for [LinkpointFocusIndication].
 *
 * Provided as [ResolvedLook.tileShape] by [LinkpointTheme] and overridden by controls with
 * specialized shapes (pill buttons, chips, segmented tabs, circular icon buttons, cards). When
 * `null`, [LinkpointFocusIndication] falls back to `LocalLinkpointLook.current.tileShape`.
 */
val LocalFocusRingShape = compositionLocalOf<Shape?> { null }

/**
 * Computes an inset [Outline] shrunk by [insetPx] on all sides so that a centered stroke of width
 * `insetPx * 2f` stays strictly inside `[0, size.width] x [0, size.height]`.
 *
 * Returns `null` when [size] is too small to inset safely (callers should fall back to drawing
 * on the un-inset outline).
 */
internal fun computeInsetFocusOutline(
    shape: Shape,
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
    insetPx: Float,
): Pair<Outline, Boolean>? {
    val insetWidth = size.width - insetPx * 2f
    val insetHeight = size.height - insetPx * 2f
    if (insetWidth <= 0f || insetHeight <= 0f) return null

    return when (val baseOutline = shape.createOutline(size, layoutDirection, density)) {
        is Outline.Rectangle -> {
            val rect = baseOutline.rect
            val insetRect = Rect(
                left = rect.left + insetPx,
                top = rect.top + insetPx,
                right = rect.right - insetPx,
                bottom = rect.bottom - insetPx,
            )
            Outline.Rectangle(insetRect) to false
        }

        is Outline.Rounded -> {
            val rr = baseOutline.roundRect
            val insetRoundRect = RoundRect(
                left = rr.left + insetPx,
                top = rr.top + insetPx,
                right = rr.right - insetPx,
                bottom = rr.bottom - insetPx,
                topLeftCornerRadius = rr.topLeftCornerRadius.shrinkBy(insetPx),
                topRightCornerRadius = rr.topRightCornerRadius.shrinkBy(insetPx),
                bottomRightCornerRadius = rr.bottomRightCornerRadius.shrinkBy(insetPx),
                bottomLeftCornerRadius = rr.bottomLeftCornerRadius.shrinkBy(insetPx),
            )
            Outline.Rounded(insetRoundRect) to false
        }

        is Outline.Generic -> {
            val shrunkOutline = shape.createOutline(
                size = Size(insetWidth, insetHeight),
                layoutDirection = layoutDirection,
                density = density,
            )
            shrunkOutline to true
        }
    }
}

private fun CornerRadius.shrinkBy(insetPx: Float): CornerRadius = CornerRadius(
    x = (x - insetPx).coerceAtLeast(0f),
    y = (y - insetPx).coerceAtLeast(0f),
)

/**
 * Draws a WCAG 2.2 SC 2.4.7 / SC 1.4.11 / SC 2.4.13 two-color focus indicator ([ringWidth] primary
 * ring backed by a [haloWidth] contrasting halo on both sides) inset by half the total stroke width
 * so the outer halo never clips when a container calls `clip()` before `clickable()`, `selectable()`,
 * or `toggleable()`.
 *
 * When [focusRingStyle] is [FocusRingStyle.DOTTED], adds [extraInset] to the inset distance (e.g.
 * to clear Retro OS `2.dp` 3D bevel borders) and paints the primary ring with a dotted
 * [PathEffect.dashPathEffect] while keeping the contrasting halo stroke solid.
 */
fun DrawScope.drawInsetFocusRing(
    shape: Shape,
    ringColor: Color,
    haloColor: Color,
    ringWidth: Dp = DEFAULT_FOCUS_RING_WIDTH,
    haloWidth: Dp = DEFAULT_FOCUS_HALO_WIDTH,
    focusRingStyle: FocusRingStyle = FocusRingStyle.SOLID,
    extraInset: Dp = 0.dp,
) {
    val ringPx = ringWidth.toPx()
    val haloPx = haloWidth.toPx()
    val haloStrokePx = ringPx + haloPx * 2f
    val extraInsetPx = if (focusRingStyle == FocusRingStyle.DOTTED) {
        extraInset.toPx().coerceAtLeast(0f)
    } else {
        0f
    }
    val insetPx = haloStrokePx / 2f + extraInsetPx
    val haloStroke = Stroke(width = haloStrokePx)
    val ringStroke = Stroke(
        width = ringPx,
        pathEffect = if (focusRingStyle == FocusRingStyle.DOTTED && ringPx > 0f) {
            PathEffect.dashPathEffect(floatArrayOf(ringPx, ringPx), phase = 0f)
        } else {
            null
        },
    )

    val computed = computeInsetFocusOutline(
        shape = shape,
        size = size,
        layoutDirection = layoutDirection,
        density = this,
        insetPx = insetPx,
    )

    if (computed == null) {
        val fallbackOutline = shape.createOutline(size, layoutDirection, this)
        drawOutline(
            outline = fallbackOutline,
            color = haloColor,
            style = haloStroke,
        )
        drawOutline(
            outline = fallbackOutline,
            color = ringColor,
            style = ringStroke,
        )
        return
    }

    val (outline, needsTranslation) = computed
    if (needsTranslation) {
        translate(left = insetPx, top = insetPx) {
            drawOutline(
                outline = outline,
                color = haloColor,
                style = haloStroke,
            )
            drawOutline(
                outline = outline,
                color = ringColor,
                style = ringStroke,
            )
        }
    } else {
        drawOutline(
            outline = outline,
            color = haloColor,
            style = haloStroke,
        )
        drawOutline(
            outline = outline,
            color = ringColor,
            style = ringStroke,
        )
    }
}

/**
 * Global Compose Foundation [IndicationNodeFactory] installed into `LocalIndication` by
 * [LinkpointTheme].
 *
 * Delegates pointer ripples to Material 3 [ripple] while drawing a contrast-verified inset
 * two-color focus ring ([ResolvedLook.focusRingColor] + [ResolvedLook.focusRingHaloColor]) when
 * [FocusInteraction.Focus] is active on the control's [InteractionSource].
 */
@Immutable
class LinkpointFocusIndication(
    private val rippleFactory: IndicationNodeFactory = ripple(),
    private val ringWidth: Dp = DEFAULT_FOCUS_RING_WIDTH,
    private val haloWidth: Dp = DEFAULT_FOCUS_HALO_WIDTH,
) : IndicationNodeFactory {

    override fun create(interactionSource: InteractionSource): DelegatableNode = LinkpointFocusIndicationNode(
        interactionSource = interactionSource,
        rippleFactory = rippleFactory,
        ringWidth = ringWidth,
        haloWidth = haloWidth,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LinkpointFocusIndication) return false
        return rippleFactory == other.rippleFactory &&
            ringWidth == other.ringWidth &&
            haloWidth == other.haloWidth
    }

    override fun hashCode(): Int {
        var result = rippleFactory.hashCode()
        result = 31 * result + ringWidth.hashCode()
        result = 31 * result + haloWidth.hashCode()
        return result
    }
}

private class LinkpointFocusIndicationNode(
    interactionSource: InteractionSource,
    rippleFactory: IndicationNodeFactory,
    ringWidth: Dp,
    haloWidth: Dp,
) : DelegatingNode() {
    init {
        val _ = delegate(
            LinkpointFocusRingNode(
                interactionSource = interactionSource,
                shapeOverride = null,
                ringWidth = ringWidth,
                haloWidth = haloWidth,
            ),
        )
        val _ = delegate(rippleFactory.create(interactionSource))
    }
}

/**
 * `Modifier.Node`-based focus-ring-only indicator for Material 3 wrappers (`Button`, `FilterChip`,
 * `AssistChip`, clickable `Surface`, `NavigationRailItem`, `NavigationBarItem`) that manage their
 * own ripple indication internally and therefore do not read `LocalIndication`.
 *
 * Adds zero `Modifier.composed` allocations per frame and reads [LocalLinkpointLook] and
 * [LocalFocusRingShape] in the draw phase.
 */
fun Modifier.linkpointFocusRingIndicator(
    interactionSource: InteractionSource,
    shape: Shape? = null,
    ringWidth: Dp = DEFAULT_FOCUS_RING_WIDTH,
    haloWidth: Dp = DEFAULT_FOCUS_HALO_WIDTH,
): Modifier = this then LinkpointFocusRingElement(
    interactionSource = interactionSource,
    shapeOverride = shape,
    ringWidth = ringWidth,
    haloWidth = haloWidth,
)

private data class LinkpointFocusRingElement(
    val interactionSource: InteractionSource,
    val shapeOverride: Shape?,
    val ringWidth: Dp,
    val haloWidth: Dp,
) : ModifierNodeElement<LinkpointFocusRingNode>() {

    override fun create(): LinkpointFocusRingNode = LinkpointFocusRingNode(
        interactionSource = interactionSource,
        shapeOverride = shapeOverride,
        ringWidth = ringWidth,
        haloWidth = haloWidth,
    )

    override fun update(node: LinkpointFocusRingNode) {
        node.update(
            interactionSource = interactionSource,
            shapeOverride = shapeOverride,
            ringWidth = ringWidth,
            haloWidth = haloWidth,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "linkpointFocusRingIndicator"
        properties["interactionSource"] = interactionSource
        properties["shape"] = shapeOverride
        properties["ringWidth"] = ringWidth
        properties["haloWidth"] = haloWidth
    }
}

internal class LinkpointFocusRingNode(
    private var interactionSource: InteractionSource,
    private var shapeOverride: Shape?,
    private var ringWidth: Dp,
    private var haloWidth: Dp,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var isFocused: Boolean = false
    private var focusJob: Job? = null

    override fun onAttach() {
        startCollectingFocus()
    }

    override fun onDetach() {
        focusJob?.cancel()
        focusJob = null
        isFocused = false
    }

    fun update(
        interactionSource: InteractionSource,
        shapeOverride: Shape?,
        ringWidth: Dp,
        haloWidth: Dp,
    ) {
        val sourceChanged = this.interactionSource != interactionSource
        val visualChanged = this.shapeOverride != shapeOverride ||
            this.ringWidth != ringWidth ||
            this.haloWidth != haloWidth

        this.interactionSource = interactionSource
        this.shapeOverride = shapeOverride
        this.ringWidth = ringWidth
        this.haloWidth = haloWidth

        if (sourceChanged && isAttached) {
            focusJob?.cancel()
            if (isFocused) {
                isFocused = false
                invalidateDraw()
            }
            startCollectingFocus()
        } else if (visualChanged && isAttached) {
            invalidateDraw()
        }
    }

    private fun startCollectingFocus() {
        val source = interactionSource
        focusJob = coroutineScope.launch {
            var focusCount = 0
            source.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focusCount++
                    is FocusInteraction.Unfocus -> focusCount = (focusCount - 1).coerceAtLeast(0)
                }
                val focusedNow = focusCount > 0
                if (isFocused != focusedNow) {
                    isFocused = focusedNow
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (isFocused) {
            val look = currentValueOf(LocalLinkpointLook)
            val resolvedShape = shapeOverride ?: currentValueOf(LocalFocusRingShape) ?: look.tileShape
            drawInsetFocusRing(
                shape = resolvedShape,
                ringColor = look.focusRingColor,
                haloColor = look.focusRingHaloColor,
                ringWidth = ringWidth,
                haloWidth = haloWidth,
                focusRingStyle = look.focusRingStyle,
                extraInset = look.focusRingExtraInset,
            )
        }
    }
}
