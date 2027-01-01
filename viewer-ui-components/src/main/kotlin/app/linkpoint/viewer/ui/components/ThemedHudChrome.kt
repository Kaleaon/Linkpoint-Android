package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

/**
 * Optional ambient [FocusRequester] provided by a non-modal drawer host (such as `WorldScreen`)
 * so the outer [ThemedToolPanel] heading automatically receives initial focus on open, while
 * nested panels inside `content` reset it to `null` to avoid focus collisions.
 */
val LocalPanelHeaderFocusRequester = staticCompositionLocalOf<FocusRequester?> { null }

/**
 * Computes WCAG 2.2 AA (>= 4.5:1) content foreground and opaque reference background for
 * [ThemedHudSurface] across all [LayoutPack] styles, supporting both default pack surfaces
 * and semantic container overrides (e.g. warning/error strips).
 */
fun hudSurfaceColors(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    typography: Typography,
    extra: LinkpointColors? = null,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null,
    resolvedLook: ResolvedLook? = null,
    glassEnabled: Boolean = true,
): Pair<Color, Color> {
    val resolved = resolveLookOrDefault(pack, colorScheme, extra, resolvedLook)
    val surfaceTreatment = resolved.surfaceTreatment
    val textFloor = resolved.textFloor
    val isFrosted = surfaceTreatment == SurfaceTreatment.FROSTED
    val isGloss = surfaceTreatment == SurfaceTreatment.GLOSS
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val baseBg = when {
        containerColorOverride != null -> containerColorOverride.copy(alpha = 1f)
        pack.navChrome == NavChrome.LCARS_SPLIT_FRAME -> colorScheme.background
        pack.navChrome == NavChrome.BOTTOM_TERMINAL || pack.navChrome == NavChrome.PIP_BOY -> colorScheme.background
        isFrosted || isGloss -> colorScheme.surfaceContainerHigh
        else -> resolved.viewportOverlaySurface.copy(alpha = 1f)
    }
    val refBg = if (isGloss) {
        ColorContrast.aeroGlossCompositedSurface(base = baseBg, highlight = glossHighlight)
    } else {
        baseBg
    }
    val preferredFg = contentColorOverride ?: colorScheme.onSurface
    val fg = when {
        isFrosted && glassEnabled -> {
            val themeIsLight = extra?.isLight ?: ColorContrast.isLightSurface(baseBg)
            val polarity = resolveLiquidGlassPolarity(
                resolvedBaseColor = baseBg,
                isLightOverride = null,
                themeIsLight = themeIsLight,
                themeSpecularHighlight = extra?.specularHighlight,
                onSurface = colorScheme.onSurface,
            )
            val isLight = polarity.isLight
            val frostedHighlight = polarity.highlight
            val frostedBaseTint = if (resolved.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = baseBg,
                    overlayColor = resolved.paletteOverlayColor,
                    overlayOpacity = resolved.paletteOverlayOpacity,
                    overlayBlendMode = resolved.paletteOverlayBlendMode,
                )
            } else {
                baseBg
            }
            val frostedHudTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = frostedBaseTint,
                alpha = 0.82f,
                highlight = frostedHighlight,
                isLight = isLight,
                refractionStrength = 0.95f,
                minTextContrast = textFloor,
            )
            val frostedHudEnvelope = listOf(refBg) +
                frostedPanelCompositeEnvelope(
                    baseSurface = baseBg,
                    colorScheme = colorScheme,
                    extra = extra,
                    isLightOverride = isLight,
                    minTextContrast = textFloor,
                ) +
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = frostedHudTint,
                    highlight = frostedHighlight,
                    isLight = isLight,
                    refractionStrength = 0.95f,
                )
            val preferred = preferredFg.copy(alpha = 1f)
            val alternate = colorScheme.onSurface.copy(alpha = 1f)
            when {
                frostedHudEnvelope.all { ColorContrast.contrastRatio(preferred, it) >= textFloor } -> preferred

                frostedHudEnvelope.all { ColorContrast.contrastRatio(alternate, it) >= textFloor } -> alternate

                else -> ColorContrast.ensureMinContrastAgainstAll(
                    fg = preferred,
                    backgrounds = frostedHudEnvelope,
                    minRatio = textFloor,
                )
            }
        }

        isGloss -> ColorContrast.bestOnGlossedColor(
            base = baseBg,
            highlight = glossHighlight,
            preferred = preferredFg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )

        else -> ColorContrast.bestOnColor(
            container = refBg,
            preferred = preferredFg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
    }
    return fg to refBg
}

/**
 * Compact theme-adapted HUD surface container for lightweight cards, telemetry strips, and
 * persistent viewport overlays that reuse [panelChromeStyle] tokens (shape, container color,
 * border, elevation, and pack decorators) without a full [ThemedToolPanel] header bar.
 */
@Composable
fun ThemedHudSurface(
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null,
    borderOverride: BorderStroke? = null,
    shapeOverride: Shape? = null,
    shadowElevationOverride: Dp? = null,
    showTopStrip: Boolean = false,
    paneTitle: String? = null,
    onDismissRequest: (() -> Unit)? = null,
    allowFrostedBackdropInHost: Boolean = false,
    content: @Composable () -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = !allowFrostedBackdropInHost && LocalFrostedBackdropHost.current
    val inAeroGlossHost = !allowFrostedBackdropInHost && LocalAeroGlossHost.current
    val nestedInFrostedHost = inFrostedHost &&
        glassEnabled &&
        resolvedLook.surfaceTreatment == SurfaceTreatment.FROSTED
    val nestedInAeroGlossHost = inAeroGlossHost &&
        resolvedLook.surfaceTreatment == SurfaceTreatment.GLOSS
    val nestedInHost = nestedInFrostedHost || nestedInAeroGlossHost
    val style = panelChromeStyle(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val (rawContentColor, _) = hudSurfaceColors(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        containerColorOverride = containerColorOverride,
        contentColorOverride = contentColorOverride,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val nestedInsetColor = if (nestedInHost) {
        resolveFrostedInsetContainerColor(colorScheme = cs, isLight = lp.isLight)
    } else {
        null
    }
    val contentColor = if (nestedInFrostedHost && containerColorOverride == null && nestedInsetColor != null) {
        calibrateNestedFrostedForeground(
            rawForeground = rawContentColor,
            look = resolvedLook,
            colorScheme = cs,
            isLight = lp.isLight,
            insetColor = nestedInsetColor,
            minRatio = resolvedLook.textFloor,
        )
    } else {
        rawContentColor
    }
    val effectiveContainerColor = resolveChromeSurfaceContainerColor(
        pack = pack,
        fallbackContainerColor = containerColorOverride ?: nestedInsetColor ?: style.containerColor,
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
    )
    val isLcarsHud = pack.navChrome == NavChrome.LCARS_SPLIT_FRAME || pack.look.card == CardStyle.CAP
    val lcarsFallbackBorder = if (isLcarsHud) {
        val rawBorderColor = if (resolvedLook.cardAccentBarColor != Color.Transparent) {
            accentColor
        } else {
            resolvedLook.outlinedButtonBorder
        }
        val contrastBorderColor = ColorContrast.ensureMinContrast(
            rawBorderColor,
            effectiveContainerColor.copy(alpha = 1f),
            resolvedLook.chromeFloor,
        )
        resolvedLook.borderStroke(
            color = contrastBorderColor,
            width = resolvedLook.lcars.hudSurfaceBorderWidth,
        )
    } else {
        null
    }
    val nestedInsetFallbackBorder = when {
        nestedInFrostedHost && nestedInsetColor != null -> resolveNestedFrostedChromeInsetBorder(
            look = resolvedLook,
            colorScheme = cs,
            isLight = lp.isLight,
            insetColor = containerColorOverride ?: nestedInsetColor,
        )

        nestedInAeroGlossHost && nestedInsetColor != null -> resolveNestedAeroGlossChromeInsetBorder(
            look = resolvedLook,
            colorScheme = cs,
            isLight = lp.isLight,
            baseSurface = containerColorOverride ?: style.containerColor,
            insetColor = containerColorOverride ?: nestedInsetColor,
        )

        else -> null
    }
    val borderPolicy = resolveHudSurfaceBorderPolicy(
        pack = pack,
        styleBorder = style.border,
        fallbackBorder = nestedInsetFallbackBorder
            ?: resolvedLook.viewportOverlayBorder
            ?: resolvedLook.panelBorder
            ?: lcarsFallbackBorder
            ?: resolvedLook.borderStroke(color = cs.outlineVariant, width = 1.dp),
        borderOverride = borderOverride,
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
    )
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val modalTransitionCloseAudio = LocalModalTransitionCloseAudio.current
    val currentModalTransitionCloseAudio by rememberUpdatedState(modalTransitionCloseAudio)
    val overlayAccessibilityModifier = Modifier
        .then(
            if (!paneTitle.isNullOrBlank()) {
                Modifier.accessibleOverlayPane(paneTitle)
            } else {
                Modifier
            },
        )
        .then(
            if (onDismissRequest != null) {
                Modifier.onPreviewKeyEvent { keyEvent ->
                    if (
                        keyEvent.key == Key.Escape &&
                        shouldDismissOverlayOnKeyEvent(
                            key = keyEvent.key,
                            type = keyEvent.type,
                            canDismiss = true,
                        )
                    ) {
                        val emitModalCloseAudio = currentModalTransitionCloseAudio
                        if (emitModalCloseAudio != null) {
                            emitModalCloseAudio()
                        } else {
                            currentPerformUiAudio(UiInteractionSound.DRAWER_CLOSE)
                        }
                        currentOnDismissRequest?.invoke()
                        true
                    } else {
                        false
                    }
                }
            } else {
                Modifier
            },
        )
    val resolvedShape = shapeOverride ?: style.shape
    val overrideCornerRadii = resolveHudSurfaceOverrideCornerRadii(shapeOverride)
    val elevation = if (nestedInHost) {
        ChromeElevation(tonal = 0.dp, shadow = 0.dp)
    } else {
        chromeElevationFor(
            shadowPolicy = style.shadowPolicy,
            elevatedShadow = 8.dp,
            bevelShadow = 2.dp,
            isTransparentSurface = effectiveContainerColor == Color.Transparent,
            flatOverlayChrome = style.flatOverlayChrome,
            suppressTonalElevation = style.suppressTonalElevation,
        )
    }
    val resolvedShadowElevation = shadowElevationOverride ?: elevation.shadow
    val decorationKind = resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
    )
    val isFrostedHost = decorationKind == ChromeSurfaceDecorationKind.FROSTED
    val isAeroGlossHost = decorationKind == ChromeSurfaceDecorationKind.GLOSS
    val porcelainOwnsFill = decorationKind == ChromeSurfaceDecorationKind.AQUA_PORCELAIN &&
        effectiveContainerColor != Color.Transparent
    val surfaceModifier = modifier
        .then(overlayAccessibilityModifier)
        .then(
            if (porcelainOwnsFill && resolvedShadowElevation > 0.dp) {
                Modifier.shadow(elevation = resolvedShadowElevation, shape = resolvedShape, clip = false)
            } else {
                Modifier
            },
        )
        .rememberThemedChromeSurfaceDecoration(
            pack = pack,
            accentColor = accentColor,
            colorScheme = cs,
            glassAlpha = 0.82f,
            containerColorOverride = containerColorOverride,
            bottomCornerRadius = overrideCornerRadii?.bottomStart,
            rimBorderColor = borderPolicy.rimBorderColor,
            rimBorderWidth = borderPolicy.rimBorderWidth,
            cornerRadius = overrideCornerRadii?.topStart,
            drawRim = borderPolicy.surfaceBorder == null,
            glassEnabled = glassEnabled,
            cornerRadii = overrideCornerRadii,
            frameSurfaceBackground = effectiveContainerColor,
            paintPorcelainBaseFill = porcelainOwnsFill,
            allowFrostedBackdropInHost = allowFrostedBackdropInHost,
        )
    val glossContainerColor = containerColorOverride ?: cs.surfaceContainerHigh

    ThemedSurface(
        modifier = surfaceModifier,
        role = ThemedSurfaceRole.PANEL,
        shape = resolvedShape,
        containerColor = if (porcelainOwnsFill) Color.Transparent else effectiveContainerColor,
        contentColor = contentColor,
        border = borderPolicy.surfaceBorder,
        useDefaultBorder = false,
        tonalElevation = if (porcelainOwnsFill) 0.dp else elevation.tonal,
        shadowElevation = if (porcelainOwnsFill) 0.dp else resolvedShadowElevation,
        applySurfaceTreatment = false,
        allowSurfaceTreatment = false,
        backdropColor = if (porcelainOwnsFill) effectiveContainerColor else null,
    ) {
        CompositionLocalProvider(LocalAeroGlossHost provides ((nestedInAeroGlossHost || isAeroGlossHost) && glassEnabled)) {
            FrostedBackdropScope(
                active = isFrostedHost,
                containerTint = containerColorOverride ?: cs.surfaceContainerHigh,
                rawContentColor = contentColor,
                glassAlpha = 0.82f,
                refractionStrength = 0.95f,
            ) {
                GlossedBackdropScope(
                    active = isAeroGlossHost,
                    containerColor = glossContainerColor,
                    rawContentColor = contentColor,
                    containerAlpha = glossContainerColor.alpha,
                ) {
                    if (showTopStrip && style.topStripHeight > 0.dp) {
                        val topStripBg = if (effectiveContainerColor.alpha > 0f) {
                            effectiveContainerColor
                        } else {
                            containerColorOverride ?: style.containerColor
                        }
                        val clampedTopStripColor = resolveHudSurfaceTopStripColor(
                            accentColor = accentColor,
                            surfaceBackground = topStripBg,
                            chromeFloor = resolvedLook.chromeFloor,
                        )
                        Column {
                            Box(Modifier.fillMaxWidth().height(style.topStripHeight).background(clampedTopStripColor))
                            content()
                        }
                    } else {
                        content()
                    }
                }
            }
        }
    }
}

/** Resolved contrast-safe surface, border, and prompt text colors for [ThemedTerminalBanner]. */
data class TerminalBannerColors(
    val containerColor: Color,
    val borderColor: Color,
    val promptTextColor: Color,
    val border: BorderStroke,
)

/**
 * Resolves WCAG-compliant banner surface, border, and prompt text colors for [ThemedTerminalBanner],
 * respecting [ResolvedLook.chromeFloor] and [ResolvedLook.textFloor] across standard and High
 * Contrast modes.
 */
fun resolveTerminalBannerColors(
    layout: LayoutPack,
    colorScheme: ColorScheme,
    look: ResolvedLook,
): TerminalBannerColors {
    val bannerSurface = look.headerBackground
    val rawBorderColor = ColorContrast.ensureMinContrast(
        colorScheme.primary,
        bannerSurface,
        look.chromeFloor,
    )
    val border = look.borderStroke(
        color = rawBorderColor,
        width = layout.borderWidth.coerceAtLeast(1.dp),
        containerColor = bannerSurface,
    )
    val resolvedBorderColor = (border.brush as? SolidColor)?.value ?: rawBorderColor
    val promptTextColor = ColorContrast.ensureMinContrast(
        look.headerForeground,
        bannerSurface,
        look.textFloor,
    )
    return TerminalBannerColors(
        containerColor = bannerSurface,
        borderColor = resolvedBorderColor,
        promptTextColor = promptTextColor,
        border = border,
    )
}

/**
 * Framed wireframe terminal banner with a `1.dp` contrast-verified border, a bold `>` prompt
 * cue, and a bottom rule matching the Terminal layout grid language.
 */
@Composable
fun ThemedTerminalBanner(
    label: String,
    modifier: Modifier = Modifier,
) {
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bannerColors = resolveTerminalBannerColors(
        layout = layout,
        colorScheme = cs,
        look = look,
    )
    val bannerLabel = label
        .removePrefix("//")
        .trimStart()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = bannerColors.containerColor,
            border = bannerColors.border,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Text(
                    text = ">",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = bannerColors.promptTextColor,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Text(
                    text = bannerLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = bannerColors.promptTextColor,
                )
            }
        }
        ThemedHorizontalDivider()
    }
}
