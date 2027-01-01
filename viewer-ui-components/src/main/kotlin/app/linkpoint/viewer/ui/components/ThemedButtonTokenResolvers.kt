package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

/**
 * Propagates the paired semantic contrast color from a colored [ThemedSurface], [ThemedCard], or
 * [ThemedClickableSurface] (`primaryContainer`, `secondaryContainer`, `tertiaryContainer`, or
 * `errorContainer`) or an opaque colored [PanelChromeHeader] (such as `HeadStyle.SWEEP`) to
 * descendant [ThemedButton] controls with [ThemedButtonVariant.OUTLINED],
 * [ThemedButtonVariant.PRIMARY], [ThemedButtonVariant.TONAL], or [ThemedButtonVariant.TEXT].
 * Standard surfaces reset this local to `null` so nested cards restore default surface calibration.
 */
val LocalThemedContainerContrastColor = compositionLocalOf<Color?> { null }

/**
 * Propagates the opaque host container background color paired with
 * [LocalThemedContainerContrastColor] so [ThemedButtonVariant.PRIMARY] and
 * [ThemedButtonVariant.TONAL] only adapt when their default fills collide with the host container
 * below [ResolvedLook.chromeFloor], and [ThemedButtonVariant.TEXT] verifies enabled and disabled
 * foreground contrast against the host background.
 */
val LocalThemedContainerBackgroundColor = compositionLocalOf<Color?> { null }

fun resolveThemedContainerContrastColor(
    containerColor: Color,
    colorScheme: ColorScheme,
): Color? = when (containerColor) {
    colorScheme.primaryContainer -> colorScheme.onPrimaryContainer
    colorScheme.secondaryContainer -> colorScheme.onSecondaryContainer
    colorScheme.tertiaryContainer -> colorScheme.onTertiaryContainer
    colorScheme.errorContainer -> colorScheme.onErrorContainer
    else -> null
}

@Immutable
data class MacAquaButtonGelStyle(
    val base: Color,
    val highlight: Color,
    val contentColor: Color?,
    val specularPeakSurface: Color,
    val cornerRadius: Dp,
)

/**
 * Resolves the Mac OS X Aqua liquid-gel capsule styling for an enabled filled [ThemedButton],
 * [ThemedChip], [ThemedTab], or [ThemedFilledTonalIconButton], forwarding [foreground] and
 * [alternateForeground] to [resolveMacAquaGelStyle] for luminance-safe specular highlight
 * attenuation, light-container grounding (`relativeLuminance >= 0.45`), and pressed deepening.
 */
fun resolveMacAquaButtonGelStyle(
    containerColor: Color,
    primary: Color,
    scrim: Color,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
    foreground: Color? = null,
    alternateForeground: Color? = null,
    pressed: Boolean = false,
    cornerRadius: Dp = 999.dp,
): MacAquaButtonGelStyle {
    val effectiveContainer = if (policy.forceOpaqueContainer && containerColor != Color.Transparent) {
        containerColor.copy(alpha = 1f)
    } else {
        containerColor
    }
    val resolved = resolveMacAquaGelStyle(
        containerColor = effectiveContainer,
        primary = primary,
        scrim = scrim,
        specularHighlight = specularHighlight,
        foreground = foreground,
        alternateForeground = alternateForeground,
        minContrastRatio = policy.textFloor,
        pressed = pressed,
        cornerRadius = cornerRadius,
        allowSpecular = policy.allowGelSpecular,
    )
    return MacAquaButtonGelStyle(
        base = resolved.base,
        highlight = resolved.highlight,
        contentColor = resolved.contentColor,
        specularPeakSurface = resolved.specularPeakSurface,
        cornerRadius = resolved.cornerRadius,
    )
}

/**
 * Resolves the corner radius for Mac OS X Aqua gel and porcelain interactive controls.
 *
 * Returns `999.dp` for default capsule shapes (`shape == null` or `shape == defaultShape`),
 * extracts the exact uniform radius for custom symmetric shapes (including `0.dp` for
 * [RectangleShape] and `999.dp` for [CircleShape]), and falls back to [fallbackCornerRadius]
 * for asymmetric or arbitrary custom shapes.
 */
fun resolveMacAquaControlCornerRadius(
    shape: Shape?,
    defaultShape: Shape,
    fallbackCornerRadius: Dp,
): Dp {
    if (shape == null || shape == defaultShape) return 999.dp
    return resolveThemedSurfaceUniformCornerRadius(shape) ?: fallbackCornerRadius
}

fun shouldSuppressThemedFilterChipBorder(
    isRetroBevel: Boolean,
    useFrostedGlass: Boolean,
    useAeroGloss: Boolean,
    useAquaSelectedGel: Boolean,
): Boolean = isRetroBevel || useFrostedGlass || useAeroGloss || useAquaSelectedGel

fun resolveThemedContainerPrimaryButtonColors(
    containerContrastColor: Color,
    containerBackgroundColor: Color?,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
): Pair<Color, Color>? {
    val hostBg = containerBackgroundColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?.copy(alpha = 1f)
        ?: return null
    val defaultFill = look.primaryButtonContainer.copy(alpha = 1f)
    if (ColorContrast.contrastRatio(defaultFill, hostBg) >= look.chromeFloor) {
        return null
    }
    val adaptedContainer = ColorContrast.ensureMinContrast(
        fg = containerContrastColor.copy(alpha = 1f),
        bg = hostBg,
        minRatio = look.chromeFloor,
    )
    val textFloor = ColorContrast.textFloor(stateTokens.highContrast)
    val adaptedContent = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        ColorContrast.bestOnGlossedColor(
            base = adaptedContainer,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = hostBg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.bestOnColor(
            container = adaptedContainer,
            preferred = hostBg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    }
    return adaptedContainer to adaptedContent
}

fun resolveThemedContainerTextButtonColors(
    containerContrastColor: Color,
    containerBackgroundColor: Color?,
    stateTokens: ThemedControlStateTokens,
): Pair<Color, Color> {
    val hostBg = containerBackgroundColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?.copy(alpha = 1f)
    val enabledContent = if (hostBg != null) {
        ColorContrast.ensureMinContrast(
            fg = containerContrastColor.copy(alpha = 1f),
            bg = hostBg,
            minRatio = ColorContrast.textFloor(stateTokens.highContrast),
        )
    } else {
        containerContrastColor
    }
    val disabledContent = if (hostBg != null) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(enabledContent, hostBg, 0.32f),
            bg = hostBg,
            minRatio = ColorContrast.chromeFloor(stateTokens.highContrast),
        )
    } else {
        stateTokens.buttonTextDisabledContentColor
    }
    return enabledContent to disabledContent
}

fun resolveThemedContainerTonalButtonColors(
    containerContrastColor: Color,
    containerBackgroundColor: Color?,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
): Pair<Color, Color>? {
    val hostBg = containerBackgroundColor?.takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?.copy(alpha = 1f)
        ?: return null
    val defaultFill = if (look.tonalButtonContainer.alpha < 1f) {
        ColorContrast.compositeOver(look.tonalButtonContainer, hostBg)
    } else {
        look.tonalButtonContainer.copy(alpha = 1f)
    }
    if (ColorContrast.contrastRatio(defaultFill, hostBg) >= look.chromeFloor) {
        return null
    }
    val adaptedContainer = ColorContrast.ensureMinContrast(
        fg = containerContrastColor.copy(alpha = 1f),
        bg = hostBg,
        minRatio = look.chromeFloor,
    )
    val textFloor = ColorContrast.textFloor(stateTokens.highContrast)
    val adaptedContent = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        ColorContrast.bestOnGlossedColor(
            base = adaptedContainer,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = hostBg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    } else {
        ColorContrast.bestOnColor(
            container = adaptedContainer,
            preferred = hostBg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    }
    return adaptedContainer to adaptedContent
}

fun resolvePanelHeaderContainerContrastColor(style: PanelChromeStyle): Color? = if (
    !style.useMacAquaPinstripeHeader &&
    style.headerBackground != Color.Transparent &&
    style.headerBackground != Color.Unspecified &&
    style.headerBackground.alpha >= 1f
) {
    style.titleColor
} else {
    null
}

@Composable
fun ProvidePanelHeaderActionContrast(
    style: PanelChromeStyle,
    content: @Composable () -> Unit,
) {
    val headerContainerContrast = resolvePanelHeaderContainerContrastColor(style)
    val headerContainerBg = if (headerContainerContrast != null) style.headerBackground else null
    CompositionLocalProvider(
        LocalContentColor provides style.closeIconTint,
        LocalThemedContainerContrastColor provides headerContainerContrast,
        LocalThemedContainerBackgroundColor provides headerContainerBg,
        content = content,
    )
}

fun resolveThemedContainerOutlinedButtonColors(
    contentColor: Color,
    stateTokens: ThemedControlStateTokens,
    containerBackgroundColor: Color? = null,
): Pair<Color, Color> {
    val hostBg = containerBackgroundColor?.takeIf {
        it != Color.Transparent && it != Color.Unspecified && it.alpha >= 1f
    }?.copy(alpha = 1f)
    val disabledContent = if (hostBg != null) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(contentColor.copy(alpha = 1f), hostBg, 0.32f),
            bg = hostBg,
            minRatio = ColorContrast.chromeFloor(stateTokens.highContrast),
        )
    } else {
        stateTokens.buttonOutlinedDisabledContentColor
    }
    return contentColor to disabledContent
}

@Composable
fun themedContainerOutlinedButtonColors(
    contentColor: Color,
    look: ResolvedLook = LocalLinkpointLook.current,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(
        look = look,
        colorScheme = colorScheme,
    ),
    containerBackgroundColor: Color? = LocalThemedContainerBackgroundColor.current,
): ButtonColors {
    val (enabledContent, disabledContent) = resolveThemedContainerOutlinedButtonColors(
        contentColor = contentColor,
        stateTokens = stateTokens,
        containerBackgroundColor = containerBackgroundColor,
    )
    return ButtonDefaults.outlinedButtonColors(
        containerColor = Color.Transparent,
        contentColor = enabledContent,
        disabledContainerColor = stateTokens.buttonOutlinedDisabledContainerColor,
        disabledContentColor = disabledContent,
    )
}

data class ThemedLinearProgressStyle(
    val strokeCap: StrokeCap,
    val gapSize: Dp?,
    val suppressStopIndicator: Boolean,
)

fun resolveThemedLinearProgressStyle(
    progressTrackShape: Shape,
    cornerProfile: CornerProfile? = null,
): ThemedLinearProgressStyle = if (
    cornerProfile == CornerProfile.SHARP ||
    progressTrackShape == RectangleShape ||
    progressTrackShape is CutCornerShape
) {
    ThemedLinearProgressStyle(
        strokeCap = StrokeCap.Butt,
        gapSize = 0.dp,
        suppressStopIndicator = true,
    )
} else {
    ThemedLinearProgressStyle(
        strokeCap = ProgressIndicatorDefaults.LinearStrokeCap,
        gapSize = null,
        suppressStopIndicator = false,
    )
}

fun resolveThemedLinearProgressStyle(look: ResolvedLook): ThemedLinearProgressStyle = resolveThemedLinearProgressStyle(
    progressTrackShape = look.progressTrackShape,
    cornerProfile = look.cornerProfile,
)

fun resolveThemedCircularProgressStrokeCap(
    progressTrackShape: Shape,
    cornerProfile: CornerProfile? = null,
): StrokeCap = if (
    cornerProfile == CornerProfile.SHARP ||
    progressTrackShape == RectangleShape ||
    progressTrackShape is CutCornerShape
) {
    StrokeCap.Butt
} else {
    StrokeCap.Round
}

fun resolveThemedCircularProgressStrokeCap(look: ResolvedLook): StrokeCap = resolveThemedCircularProgressStrokeCap(
    progressTrackShape = look.progressTrackShape,
    cornerProfile = look.cornerProfile,
)
