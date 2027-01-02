package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens

const val VIEWPORT_OVERLAY_TOP_SCRIM_STRONG_ALPHA: Float = 0.92f
const val VIEWPORT_OVERLAY_TOP_SCRIM_CONTROL_ALPHA: Float = 0.86f
const val VIEWPORT_OVERLAY_BOTTOM_SCRIM_CONTROL_ALPHA: Float = 0.86f
const val VIEWPORT_OVERLAY_BOTTOM_SCRIM_STRONG_ALPHA: Float = 0.94f
const val VIEWPORT_OVERLAY_GLASS_PILL_ALPHA: Float = 0.88f

/**
 * Applies [WindowInsets.safeDrawing] clearance for full-bleed viewport overlay top chrome
 * (`Top + Horizontal` edges) so status bars and display cutouts never overlap interactive controls
 * while full-bleed scrim gradients remain edge-to-edge behind system bars.
 */
@Composable
fun Modifier.viewportOverlayTopSafeAreaPadding(
    insets: WindowInsets = WindowInsets.safeDrawing,
): Modifier = windowInsetsPadding(insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))

/**
 * Applies [WindowInsets.safeDrawing] clearance for full-bleed viewport overlay bottom chrome
 * (`Bottom + Horizontal` edges) so navigation bars, gesture bars, and landscape cutouts never
 * overlap bottom controls while scrim gradients stay edge-to-edge.
 */
@Composable
fun Modifier.viewportOverlayBottomSafeAreaPadding(
    insets: WindowInsets = WindowInsets.safeDrawing,
): Modifier = windowInsetsPadding(insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))

/**
 * Pure, unit-testable scrim, pill, mode-toggle, and shutter color tokens for full-bleed camera
 * and viewport overlays.
 *
 * Follows the `resolveSharedMediaVideoOverlayColors` pattern: decorative feather stops
 * ([scrimFeather], `alpha = 0f`) sit strictly outside control bounds while interactive controls
 * render over [topScrimStrong]..[topScrimControl], [bottomScrimControl]..[bottomScrimStrong],
 * or [glassPillContainer] with WCAG 2.1 AA contrast verified over `#FFFFFF`, `#B8DCFF`, and
 * `#000000` scene backdrops across all 128 Linkpoint palette modes.
 */
@Immutable
data class ViewportOverlayScrimColors(
    val topScrimStrong: Color,
    val topScrimControl: Color,
    val bottomScrimControl: Color,
    val bottomScrimStrong: Color,
    val scrimFeather: Color,
    val onScrimText: Color,
    val onScrimIcon: Color,
    val onScrimAccent: Color,
    val glassPillContainer: Color,
    val glassPillContent: Color,
    val glassPillBorder: Color,
    val glassPillInactiveDot: Color,
    val activeAccentContainer: Color,
    val activeAccentContent: Color,
    val activeAccentBorder: Color,
    val modeSelectedContainer: Color,
    val modeSelectedContent: Color,
    val modeUnselectedContent: Color,
    val shutterRingColor: Color,
    val shutterPhotoFill: Color,
    val shutterPhotoCapturingFill: Color,
    val recordIndicatorColor: Color,
)

private fun compositeViewportOverlayOver(fg: Color, bg: Color): Color {
    val a = fg.alpha.coerceIn(0f, 1f)
    val inv = 1f - a
    return Color(
        red = fg.red * a + bg.red * inv,
        green = fg.green * a + bg.green * inv,
        blue = fg.blue * a + bg.blue * inv,
        alpha = 1f,
    )
}

/**
 * Resolves WCAG 2.1 AA contrast-verified viewport overlay scrim and control tokens from
 * [colorScheme], [extra], [look], and [controlStateTokens]. In [highContrast] mode the
 * text floor rises to 7.0:1 and the chrome floor to 4.5:1, matching LookResolver and
 * ThemedControlStateTokens.
 */
fun resolveViewportOverlayScrimColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    highContrast: Boolean = false,
    controlStateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        trackFill = extra.trackFill,
        highContrast = highContrast,
    ),
    glassEnabled: Boolean = true,
): ViewportOverlayScrimColors {
    val sceneBackdrops = listOf(
        Color(red = 0f, green = 0f, blue = 0f, alpha = 1f),
        Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f),
        Color(red = 1f, green = 1f, blue = 1f, alpha = 1f),
    )

    // High contrast raises the floors to match LookResolver /
    // ThemedControlStateTokens (text 7.0, chrome 4.5); the flag
    // previously only reached the default control-state tokens.
    val textFloor = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
    val chromeFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME

    val opaqueOverlay = !glassEnabled || look.hudOverlaySurfaceAlpha >= 1f
    val topScrimStrong = extra.overlayScrim.copy(
        alpha = if (opaqueOverlay) 1f else VIEWPORT_OVERLAY_TOP_SCRIM_STRONG_ALPHA,
    )
    val topScrimControl = extra.overlayScrim.copy(
        alpha = if (opaqueOverlay) 1f else VIEWPORT_OVERLAY_TOP_SCRIM_CONTROL_ALPHA,
    )
    val bottomScrimControl = extra.overlayScrim.copy(
        alpha = if (opaqueOverlay) 1f else VIEWPORT_OVERLAY_BOTTOM_SCRIM_CONTROL_ALPHA,
    )
    val bottomScrimStrong = extra.overlayScrim.copy(
        alpha = if (opaqueOverlay) 1f else VIEWPORT_OVERLAY_BOTTOM_SCRIM_STRONG_ALPHA,
    )
    val scrimFeather = extra.overlayScrim.copy(alpha = 0f)
    val glassPillContainer = extra.overlayScrim.copy(
        alpha = if (opaqueOverlay) 1f else VIEWPORT_OVERLAY_GLASS_PILL_ALPHA,
    )

    val topComposited = sceneBackdrops.flatMap { backdrop ->
        listOf(
            compositeViewportOverlayOver(topScrimStrong, backdrop),
            compositeViewportOverlayOver(topScrimControl, backdrop),
        )
    }
    val bottomComposited = sceneBackdrops.flatMap { backdrop ->
        listOf(
            compositeViewportOverlayOver(bottomScrimControl, backdrop),
            compositeViewportOverlayOver(bottomScrimStrong, backdrop),
        )
    }
    val glassComposited = sceneBackdrops.flatMap { backdrop ->
        val pillOverScene = compositeViewportOverlayOver(glassPillContainer, backdrop)
        val pillOverBottom = compositeViewportOverlayOver(
            glassPillContainer,
            compositeViewportOverlayOver(bottomScrimControl, backdrop),
        )
        listOf(pillOverScene, pillOverBottom)
    }

    val onScrimText = ColorContrast.ensureMinContrastAgainstAll(
        fg = extra.onOverlayScrim,
        backgrounds = topComposited + bottomComposited,
        minRatio = textFloor,
    )
    val onScrimAccent = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = topComposited,
        minRatio = textFloor,
    )
    val glassPillContent = ColorContrast.ensureMinContrastAgainstAll(
        fg = extra.onOverlayScrim,
        backgrounds = glassComposited,
        minRatio = textFloor,
    )
    val glassPillBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = look.controlBorder,
        backgrounds = glassComposited,
        minRatio = chromeFloor,
    )
    val glassPillInactiveDot = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = glassComposited,
        minRatio = chromeFloor,
    )

    val activeAccentPair = colorScheme.opaqueContainerColors(ContainerTone.PRIMARY)
    val shutterRingColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = extra.onOverlayScrim,
        backgrounds = bottomComposited,
        minRatio = chromeFloor,
    )
    val recordIndicatorColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.error,
        backgrounds = bottomComposited,
        minRatio = chromeFloor,
    )

    return ViewportOverlayScrimColors(
        topScrimStrong = topScrimStrong,
        topScrimControl = topScrimControl,
        bottomScrimControl = bottomScrimControl,
        bottomScrimStrong = bottomScrimStrong,
        scrimFeather = scrimFeather,
        onScrimText = onScrimText,
        onScrimIcon = onScrimText,
        onScrimAccent = onScrimAccent,
        glassPillContainer = glassPillContainer,
        glassPillContent = glassPillContent,
        glassPillBorder = glassPillBorder,
        glassPillInactiveDot = glassPillInactiveDot,
        activeAccentContainer = activeAccentPair.container,
        activeAccentContent = activeAccentPair.content,
        activeAccentBorder = activeAccentPair.container,
        modeSelectedContainer = activeAccentPair.container,
        modeSelectedContent = activeAccentPair.content,
        modeUnselectedContent = glassPillContent,
        shutterRingColor = shutterRingColor,
        shutterPhotoFill = shutterRingColor,
        shutterPhotoCapturingFill = shutterRingColor.copy(alpha = controlStateTokens.disabledAlpha),
        recordIndicatorColor = recordIndicatorColor,
    )
}

/**
 * Remembers [ViewportOverlayScrimColors] derived from the active [MaterialTheme.colorScheme],
 * [LocalLinkpoint], [LocalLinkpointLook], [LocalHighContrastEnabled], and
 * [ThemedControlStateTokens], so the capturing shutter fill uses the high-contrast
 * disabled alpha instead of the standard one when high contrast is on.
 */
@Composable
fun rememberViewportOverlayScrimColors(): ViewportOverlayScrimColors {
    val colorScheme = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val controlStateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
        highContrast = highContrast,
    )
    return remember(colorScheme, extra, look, highContrast, glassEnabled, controlStateTokens) {
        resolveViewportOverlayScrimColors(
            colorScheme = colorScheme,
            extra = extra,
            look = look,
            highContrast = highContrast,
            controlStateTokens = controlStateTokens,
            glassEnabled = glassEnabled,
        )
    }
}
