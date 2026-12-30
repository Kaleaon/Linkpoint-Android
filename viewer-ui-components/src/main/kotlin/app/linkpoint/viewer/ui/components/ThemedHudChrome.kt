package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlayBorderColor
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.hudRecessedOverlayContentColor

/**
 * Applies [LocalLinkpointLook.current.monoFontFamily] and tabular numerals (`tnum`) so live
 * numeric telemetry readouts maintain steady character widths during updates.
 */
@Composable
fun TextStyle.withTelemetryTabularMono(): TextStyle = copy(
    fontFamily = LocalLinkpointLook.current.monoFontFamily,
    fontFeatureSettings = "tnum",
)

data class HudSurfaceBorderPolicy(
    val surfaceBorder: BorderStroke?,
    val rimBorderColor: Color?,
    val rimBorderWidth: Dp,
)

fun resolveHudSurfaceBorderPolicy(
    pack: LayoutPack,
    styleBorder: BorderStroke?,
    fallbackBorder: BorderStroke?,
    borderOverride: BorderStroke? = null,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): HudSurfaceBorderPolicy {
    val usesFrostedShader = resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = hasContainerColorOverride,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
    ) == ChromeSurfaceDecorationKind.FROSTED
    if (usesFrostedShader) {
        val overrideSolidColor = (borderOverride?.brush as? SolidColor)?.value
        return if (borderOverride != null && overrideSolidColor != null) {
            HudSurfaceBorderPolicy(
                surfaceBorder = null,
                rimBorderColor = overrideSolidColor,
                rimBorderWidth = borderOverride.width,
            )
        } else {
            HudSurfaceBorderPolicy(
                surfaceBorder = borderOverride,
                rimBorderColor = null,
                rimBorderWidth = 1.dp,
            )
        }
    }
    val toolPanelChrome = LookResolver.toolPanelChromeFor(pack)
    if (toolPanelChrome.frameOwnsOuterBorder) {
        return when (toolPanelChrome.surfaceCornerFrame) {
            SurfaceCornerFrame.STARGATE_TACTICAL_FRAME -> HudSurfaceBorderPolicy(
                surfaceBorder = null,
                rimBorderColor = null,
                rimBorderWidth = 1.dp,
            )

            SurfaceCornerFrame.ART_DECO_STEPPED_FRAME -> {
                val overrideSolidColor = (borderOverride?.brush as? SolidColor)?.value
                    ?.takeIf { it != Color.Unspecified }
                if (borderOverride != null && overrideSolidColor != null) {
                    HudSurfaceBorderPolicy(
                        surfaceBorder = null,
                        rimBorderColor = overrideSolidColor,
                        rimBorderWidth = borderOverride.width,
                    )
                } else {
                    HudSurfaceBorderPolicy(
                        surfaceBorder = null,
                        rimBorderColor = null,
                        rimBorderWidth = 1.dp,
                    )
                }
            }

            else -> HudSurfaceBorderPolicy(
                surfaceBorder = borderOverride,
                rimBorderColor = null,
                rimBorderWidth = 1.dp,
            )
        }
    }
    val needsLcarsFrame = pack.navChrome == NavChrome.LCARS_SPLIT_FRAME || pack.look.card == CardStyle.CAP
    val baseTreatment = LookResolver.effectiveSurfaceTreatment(pack, highContrast = false)
    val resolvedSurfaceBorder = borderOverride
        ?: styleBorder
        ?: if (
            needsLcarsFrame ||
            (baseTreatment == SurfaceTreatment.FROSTED && (hasContainerColorOverride || !glassEnabled || highContrast)) ||
            (baseTreatment == SurfaceTreatment.GLOSS && highContrast)
        ) {
            fallbackBorder
        } else {
            null
        }
    return HudSurfaceBorderPolicy(
        surfaceBorder = resolvedSurfaceBorder,
        rimBorderColor = null,
        rimBorderWidth = 1.dp,
    )
}

fun resolveStargateChromeCornerRadii(
    cornerRadii: SurfaceCornerRadii?,
    cornerRadius: Dp?,
    bottomCornerRadius: Dp?,
    fallbackChamfer: Dp = 8.dp,
): SurfaceCornerRadii {
    if (cornerRadii != null) return cornerRadii
    val top = cornerRadius ?: fallbackChamfer
    val bottom = bottomCornerRadius ?: cornerRadius ?: fallbackChamfer
    return SurfaceCornerRadii.topBottom(top = top, bottom = bottom)
}

fun resolveCyberpunkChromeCornerRadii(
    cornerRadii: SurfaceCornerRadii?,
    cornerRadius: Dp?,
    bottomCornerRadius: Dp?,
    fallbackCutSize: Dp = 8.dp,
): SurfaceCornerRadii {
    if (cornerRadii != null) return cornerRadii
    val top = cornerRadius ?: fallbackCutSize
    val bottom = bottomCornerRadius ?: cornerRadius ?: fallbackCutSize
    return SurfaceCornerRadii(
        topStart = 0.dp,
        topEnd = top,
        bottomEnd = 0.dp,
        bottomStart = bottom,
    )
}

fun resolveHudSurfaceTopStripColor(
    accentColor: Color,
    surfaceBackground: Color,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): Color = ColorContrast.ensureMinContrast(
    fg = accentColor,
    bg = surfaceBackground.copy(alpha = 1f),
    minRatio = chromeFloor,
)

/**
 * Resolves the [ArtDecoMetallicStyle] for shared chrome surfaces when [pack] uses
 * [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME], reading [LocalLinkpoint] metallic tokens alongside
 * reduced-motion and high-contrast accessibility state. Returns `null` for non-Art-Deco packs.
 */
@Composable
fun rememberChromeArtDecoMetallicStyle(
    pack: LayoutPack,
    accentColor: Color,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    highContrast: Boolean = rememberHighContrastEnabled(),
): ArtDecoMetallicStyle? {
    if (LookResolver.toolPanelChromeFor(pack).surfaceCornerFrame != SurfaceCornerFrame.ART_DECO_STEPPED_FRAME) {
        return null
    }
    val metallic = LocalLinkpoint.current.metallic
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    return remember(metallic, accentColor, reducedMotion, highContrast, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = accentColor,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            surfaceBackground = surfaceBackground,
        )
    }
}

/**
 * Resolves the [ArtDecoMetallicStyle] for [themedChromeSurfaceDecoration], calibrating any
 * semantic [rimBorderColor] override against [surfaceBackground] at WCAG AA chrome/text contrast
 * floors instead of painting a colliding flat surface border.
 */
fun resolveArtDecoChromeRimStyle(
    artDecoMetallicStyle: ArtDecoMetallicStyle?,
    accentColor: Color,
    rimBorderColor: Color?,
    highContrast: Boolean,
    surfaceBackground: Color,
): ArtDecoMetallicStyle = if (rimBorderColor != null) {
    resolveArtDecoMetallicStyle(
        metallic = null,
        fallbackAccent = rimBorderColor,
        highContrast = highContrast,
        surfaceBackground = surfaceBackground,
    )
} else {
    artDecoMetallicStyle ?: resolveArtDecoMetallicStyle(
        metallic = null,
        fallbackAccent = accentColor,
        highContrast = highContrast,
        surfaceBackground = surfaceBackground,
    )
}

/**
 * Composable entry point for [themedChromeSurfaceDecoration] that automatically resolves
 * [ArtDecoMetallicStyle] from [LocalLinkpoint] and accessibility state whenever [pack] uses
 * [SurfaceCornerFrame.ART_DECO_STEPPED_FRAME].
 */
@Composable
fun Modifier.rememberThemedChromeSurfaceDecoration(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    glassAlpha: Float = 0.82f,
    containerColorOverride: Color? = null,
    bottomCornerRadius: Dp? = null,
    rimBorderColor: Color? = null,
    rimBorderWidth: Dp = 1.dp,
    cornerRadius: Dp? = null,
    drawRim: Boolean = true,
    glassEnabled: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    showChevronNotches: Boolean = true,
    topSurfaceColor: Color? = null,
    frameContainerColor: Color? = null,
    frameSurfaceBackground: Color = containerColorOverride ?: colorScheme.surfaceContainerLow,
): Modifier {
    val highContrast = LocalLinkpointLook.current.highContrast
    val artDecoMetallicStyle = rememberChromeArtDecoMetallicStyle(
        pack = pack,
        accentColor = accentColor,
        surfaceBackground = frameSurfaceBackground,
        highContrast = highContrast,
    )
    return themedChromeSurfaceDecoration(
        pack = pack,
        accentColor = accentColor,
        colorScheme = colorScheme,
        glassAlpha = glassAlpha,
        containerColorOverride = containerColorOverride,
        bottomCornerRadius = bottomCornerRadius,
        rimBorderColor = rimBorderColor,
        rimBorderWidth = rimBorderWidth,
        cornerRadius = cornerRadius,
        drawRim = drawRim,
        glassEnabled = glassEnabled,
        cornerRadii = cornerRadii,
        artDecoMetallicStyle = artDecoMetallicStyle,
        highContrast = highContrast,
        showChevronNotches = showChevronNotches,
        topSurfaceColor = topSurfaceColor,
        frameContainerColor = frameContainerColor,
        artDecoSurfaceBackground = frameSurfaceBackground,
    )
}

fun Modifier.themedChromeSurfaceDecoration(
    pack: LayoutPack,
    accentColor: Color,
    colorScheme: ColorScheme,
    glassAlpha: Float = 0.82f,
    containerColorOverride: Color? = null,
    bottomCornerRadius: Dp? = null,
    rimBorderColor: Color? = null,
    rimBorderWidth: Dp = 1.dp,
    cornerRadius: Dp? = null,
    drawRim: Boolean = true,
    glassEnabled: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    artDecoMetallicStyle: ArtDecoMetallicStyle? = null,
    highContrast: Boolean = false,
    showChevronNotches: Boolean = true,
    topSurfaceColor: Color? = null,
    frameContainerColor: Color? = null,
    artDecoSurfaceBackground: Color? = null,
): Modifier {
    val treatmentModifier = when (
        resolveChromeSurfaceDecorationKind(
            pack = pack,
            hasContainerColorOverride = containerColorOverride != null,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    ) {
        ChromeSurfaceDecorationKind.FROSTED -> {
            val effectiveCornerRadius = cornerRadius ?: pack.cornerLarge
            themedLiquidGlass(
                cornerRadius = effectiveCornerRadius,
                alpha = glassAlpha,
                refractionStrength = 0.95f,
                bottomCornerRadius = bottomCornerRadius ?: effectiveCornerRadius,
                tintOverride = containerColorOverride,
                borderColor = rimBorderColor,
                rimWidth = rimBorderWidth,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        ChromeSurfaceDecorationKind.GLOSS -> {
            val glossCornerRadius = cornerRadius ?: if (pack.cornerLarge > 0.dp) pack.cornerLarge else 14.dp
            frutigerAeroGloss(
                cornerRadius = glossCornerRadius,
                tint = containerColorOverride ?: colorScheme.surfaceContainerHigh,
                bottomCornerRadius = bottomCornerRadius ?: glossCornerRadius,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        ChromeSurfaceDecorationKind.AQUA_PORCELAIN -> {
            val porcelainCornerRadius = cornerRadius ?: if (pack.cornerLarge > 0.dp) pack.cornerLarge else 14.dp
            macAquaPorcelainSurface(
                cornerRadius = porcelainCornerRadius,
                bottomCornerRadius = bottomCornerRadius ?: porcelainCornerRadius,
                cornerRadii = cornerRadii,
                containerColor = containerColorOverride ?: Color.Unspecified,
            )
        }

        ChromeSurfaceDecorationKind.BEVEL -> if (LookResolver.isSharpBevel(pack)) {
            val retroBevel = LookResolver.retroControlBevelFor(pack)
            bevel3DFrame(
                raised = retroBevel.raisedPolarity,
                thickness = if (retroBevel.enabled) retroBevel.thickness else 2.dp,
                doubleBevel = retroBevel.doubleBevel,
            )
        } else {
            val bevelCornerRadius = cornerRadius ?: pack.cornerLarge
            roundedTactileBevel(
                cornerRadius = bevelCornerRadius,
                bottomCornerRadius = bottomCornerRadius ?: bevelCornerRadius,
                raised = true,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        ChromeSurfaceDecorationKind.STANDARD -> this
    }
    return when (LookResolver.toolPanelChromeFor(pack).surfaceCornerFrame) {
        SurfaceCornerFrame.PIP_BOY_BRACKETS -> treatmentModifier.pipBoyCornerBrackets(
            color = resolvePipBoyTacticalAccentColor(
                accentColor = accentColor,
                surfaceBackground = frameContainerColor ?: containerColorOverride ?: colorScheme.surfaceContainerLow,
                highContrast = highContrast,
            ),
        )

        SurfaceCornerFrame.STARGATE_TACTICAL_FRAME -> treatmentModifier.stargateTacticalFrameForSurface(
            accentColor = accentColor,
            containerColor = frameContainerColor ?: containerColorOverride ?: colorScheme.surfaceContainerLow,
            colorScheme = colorScheme,
            chamferSize = 8.dp,
            showChevronNotches = showChevronNotches,
            topSurfaceColor = topSurfaceColor,
            cornerRadii = resolveStargateChromeCornerRadii(
                cornerRadii = cornerRadii,
                cornerRadius = cornerRadius,
                bottomCornerRadius = bottomCornerRadius,
            ),
        )

        SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS -> {
            val tactical = cyberpunkTacticalColors(
                colorScheme = colorScheme,
                accentColor = accentColor,
                surfaceBackground = containerColorOverride ?: colorScheme.surfaceContainerLow,
                highContrast = highContrast,
            )
            treatmentModifier.cyberpunkCornerTicks(
                color = tactical.tick,
                cornerRadii = resolveCyberpunkChromeCornerRadii(
                    cornerRadii = cornerRadii,
                    cornerRadius = cornerRadius,
                    bottomCornerRadius = bottomCornerRadius,
                ),
            )
        }

        SurfaceCornerFrame.ART_DECO_STEPPED_FRAME -> {
            val resolvedStyle = resolveArtDecoChromeRimStyle(
                artDecoMetallicStyle = artDecoMetallicStyle,
                accentColor = accentColor,
                rimBorderColor = rimBorderColor,
                highContrast = highContrast,
                surfaceBackground = artDecoSurfaceBackground
                    ?: frameContainerColor
                    ?: containerColorOverride
                    ?: colorScheme.surfaceContainerLow,
            )
            val outerStrokeWidth = if (rimBorderColor != null) rimBorderWidth else 1.dp
            val bracketStrokeWidth = if (rimBorderColor != null) maxOf(1.5.dp, rimBorderWidth) else 1.5.dp
            treatmentModifier.artDecoSteppedFrame(
                style = resolvedStyle,
                outerStrokeWidth = outerStrokeWidth,
                bracketStrokeWidth = bracketStrokeWidth,
                drawOuterPerimeter = drawRim,
            )
        }

        SurfaceCornerFrame.NONE -> treatmentModifier
    }
}

@Composable
fun PanelLeadingDecoration(
    badge: PanelLeadingBadge,
    accentColor: Color,
) {
    when (badge) {
        PanelLeadingBadge.NONE -> Unit

        PanelLeadingBadge.ORBITAL_DOT -> {
            val badgeShape = LocalLinkpointLook.current.badgeShape
            Box(
                Modifier
                    .size(width = 10.dp, height = 10.dp)
                    .clip(badgeShape)
                    .background(accentColor),
            )
        }

        PanelLeadingBadge.STARGATE_CHEVRON -> Box(
            Modifier
                .size(width = 14.dp, height = 6.dp)
                .clip(ChamferedCornerShape(2.dp))
                .background(accentColor),
        )

        PanelLeadingBadge.WINAMP_BAR -> Box(
            Modifier
                .width(12.dp)
                .height(4.dp)
                .background(accentColor.copy(alpha = 0.7f)),
        )

        PanelLeadingBadge.MAC_AQUA_TRAFFIC_LIGHTS -> MacAquaTrafficLights()

        PanelLeadingBadge.M3_PILL -> {
            val badgeShape = LocalLinkpointLook.current.badgeShape
            Box(
                Modifier
                    .width(4.dp)
                    .height(22.dp)
                    .clip(badgeShape)
                    .background(accentColor),
            )
        }

        PanelLeadingBadge.PSP_DOT -> Box(
            Modifier
                .size(8.dp)
                .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                .background(accentColor)
                .testTag("panel_leading_psp_dot")
                .clearAndSetSemantics {},
        )

        PanelLeadingBadge.CYBERPUNK_BRACKET -> Row(
            modifier = Modifier.clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(width = 4.dp, height = 14.dp)
                    .clip(ChamferedCornerShape(1.5.dp))
                    .background(accentColor),
            )
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier
                    .size(width = 6.dp, height = 2.dp)
                    .background(accentColor.copy(alpha = 0.85f)),
            )
        }

        PanelLeadingBadge.ART_DECO_DIAMOND -> Text(
            text = "◆",
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
fun PanelDividerRule(style: PanelChromeStyle) {
    when (style.divider) {
        PanelDividerStyle.NONE -> Unit

        PanelDividerStyle.SINGLE -> ThemedHorizontalDivider(
            thickness = style.dividerThickness,
            color = style.dividerColor,
        )

        PanelDividerStyle.DOUBLE_EDITORIAL -> ThemedHorizontalDivider(
            modifier = Modifier.testTag("panel_double_editorial_divider"),
            style = ThemedDividerStyle.DOUBLE_EDITORIAL,
        )

        PanelDividerStyle.ART_DECO_RULE -> {
            val panelBg = if (style.containerColor.alpha > 0f) {
                style.containerColor
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
            ArtDecoRuleHeaderDivider(
                modifier = Modifier.testTag("panel_art_deco_rule_divider"),
                metallic = LocalLinkpoint.current.metallic,
                fallbackAccent = MaterialTheme.colorScheme.primary,
                showSteppedTicks = true,
                surfaceBackground = panelBg,
            )
        }
    }
}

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
            val isLight = if (containerColorOverride == null) {
                extra?.isLight ?: (ColorContrast.relativeLuminance(baseBg) >= 0.35)
            } else {
                ColorContrast.highestContrastAnchor(baseBg) == ColorContrast.anchorInk(isLight = true)
            }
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
                highlight = glossHighlight,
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
                ) +
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = frostedHudTint,
                    highlight = glossHighlight,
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
 * Scene-safe, contrast-verified container, foreground, and border colors for floating 3D HUD
 * badges, pills, and chips rendered over arbitrary `#000000`..`#FFFFFF` viewports.
 *
 * Preserves wet-glass [SurfaceTreatment.GLOSS] in standard Frutiger Aero mode (keeping backdrop
 * alpha at or above `HUD_OVERLAY_SURFACE_ALPHA` / `0.95f`, well above `minBackdropAlpha = 0.7f`)
 * while collapsing to opaque `1.0f` fills with 7.0:1 text and 4.5:1 border floors in High Contrast
 * mode.
 */
@Immutable
data class HudOverlayBadgeColors(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
)

/**
 * Pure-Kotlin contrast resolver for floating 3D HUD badges, pills, and chips.
 *
 * - Anchors every floating badge container on [ColorScheme.hudOverlaySurface] (`>= 0.95f` alpha in
 *   standard Aero; opaque `1.0f` in High Contrast, Brutalist, or when [glassEnabled] is `false`).
 * - For tinted active badges ([containerTint] with [containerTintAlpha] > 0f), blends the accent
 *   tint onto the opaque base surface before applying `hudOverlaySurfaceAlpha` so backdrop alpha
 *   stays above `minBackdropAlpha` (`0.7f`) and preserves [SurfaceTreatment.GLOSS].
 * - For nested badges inside another floating pill ([parentContainerColor] != null), composites
 *   the subtle nested tint over the parent `hudOverlaySurface` envelope before calibrating
 *   foreground ink.
 * - Calibrates [preferredContentColor] via [ColorContrast.ensureMinContrastAgainstAll] at
 *   [ResolvedLook.textFloor] across `#000000`/`#FFFFFF` composited backdrops (and their peak
 *   [ColorContrast.aeroGlossCompositedSurface] envelopes when [SurfaceTreatment.GLOSS] is active)
 *   to preserve semantic hue identity.
 * - Resolves [HudOverlayBadgeColors.borderColor] via [ColorScheme.hudOverlayBorderColor] against
 *   the resolved [HudOverlayBadgeColors.containerColor] so borders meet [ResolvedLook.chromeFloor].
 */
fun resolveHudOverlayBadgeColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    preferredContentColor: Color = colorScheme.onSurface,
    preferredBorderColor: Color = colorScheme.outlineVariant,
    containerTint: Color? = null,
    containerTintAlpha: Float = 0f,
    parentContainerColor: Color? = null,
    glassEnabled: Boolean = true,
): HudOverlayBadgeColors {
    val clampedTintAlpha = containerTintAlpha.coerceIn(0f, 1f)
    val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS && glassEnabled
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val tintOpaque = containerTint?.copy(alpha = 1f)
    val baseOpaque = when {
        parentContainerColor != null -> parentContainerColor.copy(alpha = 1f)

        tintOpaque != null && clampedTintAlpha > 0f -> colorScheme.hudOverlaySurface(
            look = look,
            glassEnabled = false,
        ).copy(alpha = 1f)

        else -> null
    }

    fun buildContainer(tintAlpha: Float): Color = when {
        baseOpaque != null && tintOpaque != null && tintAlpha > 0f -> {
            val blended = ColorContrast.blend(baseOpaque, tintOpaque, tintAlpha)
            colorScheme.hudOverlaySurface(
                look = look,
                baseColor = blended,
                glassEnabled = glassEnabled,
            )
        }

        parentContainerColor != null -> colorScheme.hudOverlaySurface(
            look = look,
            baseColor = parentContainerColor.copy(alpha = 1f),
            glassEnabled = glassEnabled,
        )

        else -> colorScheme.hudOverlaySurface(
            look = look,
            glassEnabled = glassEnabled,
        )
    }

    fun buildEnvelope(candidateContainer: Color): List<Color> {
        val baseBackdrops = buildList {
            val opaqueContainer = candidateContainer.copy(alpha = 1f)
            if (candidateContainer.alpha >= 1f) {
                add(opaqueContainer)
            } else {
                add(opaqueContainer)
                add(ColorContrast.compositeOver(candidateContainer, ColorContrast.BLACK))
                add(ColorContrast.compositeOver(candidateContainer, ColorContrast.WHITE))
                if (parentContainerColor != null) {
                    val parentOverBlack = if (parentContainerColor.alpha >= 1f) {
                        parentContainerColor.copy(alpha = 1f)
                    } else {
                        ColorContrast.compositeOver(parentContainerColor, ColorContrast.BLACK)
                    }
                    val parentOverWhite = if (parentContainerColor.alpha >= 1f) {
                        parentContainerColor.copy(alpha = 1f)
                    } else {
                        ColorContrast.compositeOver(parentContainerColor, ColorContrast.WHITE)
                    }
                    add(ColorContrast.compositeOver(candidateContainer, parentOverBlack))
                    add(ColorContrast.compositeOver(candidateContainer, parentOverWhite))
                }
            }
        }
        return if (isGloss) {
            baseBackdrops + baseBackdrops.map { bg ->
                ColorContrast.aeroGlossCompositedSurface(base = bg, highlight = glossHighlight)
            }
        } else {
            baseBackdrops
        }
    }

    var effectiveTintAlpha = clampedTintAlpha
    var containerColor = buildContainer(effectiveTintAlpha)
    var contrastEnvelope = buildEnvelope(containerColor)
    var contentColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = preferredContentColor,
        backgrounds = contrastEnvelope,
        minRatio = look.textFloor,
    )

    // If blending an accent tint pushed the container into a mid-tone WCAG luminance dead zone
    // where no foreground can meet look.textFloor across the full envelope (e.g. 7.0:1 High
    // Contrast or glossed light/dark extremes), dial back the tint weight toward the anchored
    // base surface until the contrast floor is satisfied.
    if (tintOpaque != null && effectiveTintAlpha > 0f) {
        while (
            effectiveTintAlpha > 0f &&
            contrastEnvelope.any { bg -> ColorContrast.contrastRatio(contentColor, bg) < look.textFloor }
        ) {
            effectiveTintAlpha = (effectiveTintAlpha - 0.02f).coerceAtLeast(0f)
            containerColor = buildContainer(effectiveTintAlpha)
            contrastEnvelope = buildEnvelope(containerColor)
            contentColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = preferredContentColor,
                backgrounds = contrastEnvelope,
                minRatio = look.textFloor,
            )
        }
    }

    val borderColor = colorScheme.hudOverlayBorderColor(
        look = look,
        baseColor = preferredBorderColor,
        surfaceBackground = containerColor,
        glassEnabled = glassEnabled,
    )
    return HudOverlayBadgeColors(
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
    )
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
    content: @Composable () -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val style = panelChromeStyle(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val (contentColor, _) = hudSurfaceColors(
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
    val effectiveContainerColor = resolveChromeSurfaceContainerColor(
        pack = pack,
        fallbackContainerColor = containerColorOverride ?: style.containerColor,
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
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
    val borderPolicy = resolveHudSurfaceBorderPolicy(
        pack = pack,
        styleBorder = style.border,
        fallbackBorder = resolvedLook.viewportOverlayBorder
            ?: resolvedLook.panelBorder
            ?: lcarsFallbackBorder
            ?: resolvedLook.borderStroke(color = cs.outlineVariant, width = 1.dp),
        borderOverride = borderOverride,
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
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
    val overrideCornerRadii = resolveHudSurfaceOverrideCornerRadii(shapeOverride)
    val surfaceModifier = modifier
        .then(overlayAccessibilityModifier)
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
        )

    val elevation = chromeElevationFor(
        shadowPolicy = style.shadowPolicy,
        elevatedShadow = 8.dp,
        bevelShadow = 2.dp,
        isTransparentSurface = effectiveContainerColor == Color.Transparent,
        flatOverlayChrome = style.flatOverlayChrome,
        suppressTonalElevation = style.suppressTonalElevation,
    )

    val isFrostedHost = resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = containerColorOverride != null,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
    ) == ChromeSurfaceDecorationKind.FROSTED

    ThemedSurface(
        modifier = surfaceModifier,
        role = ThemedSurfaceRole.PANEL,
        shape = shapeOverride ?: style.shape,
        containerColor = effectiveContainerColor,
        contentColor = contentColor,
        border = borderPolicy.surfaceBorder,
        useDefaultBorder = false,
        tonalElevation = elevation.tonal,
        shadowElevation = shadowElevationOverride ?: elevation.shadow,
        applySurfaceTreatment = false,
        allowSurfaceTreatment = false,
    ) {
        FrostedBackdropScope(
            active = isFrostedHost,
            containerTint = containerColorOverride ?: cs.surfaceContainerHigh,
            rawContentColor = contentColor,
            glassAlpha = 0.82f,
            refractionStrength = 0.95f,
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

/**
 * Resolves a WCAG 2.2 SC 1.4.11 (`>= 3.0:1`, or `>= 4.5:1` when [highContrast] is enabled) border
 * color for floating 3D HUD icon buttons (such as [WorldZenToggleButton]) built on
 * [hudChipBorderColor], ensuring reliable edge separation against both [colorScheme.surface] and
 * matching bright/dark 3D scene backdrops.
 */
fun resolveHudFloatingButtonBorderColor(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    highContrast: Boolean = false,
): Color {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val baseBorder = hudChipBorderColor(
        active = active,
        accent = accent,
        navChrome = navChrome,
        colorScheme = colorScheme,
        highContrast = highContrast,
    )
    // Geometric contrast midpoint between pure black and pure white is luminance ~0.18:
    // L >= 0.18 already exceeds 4.5:1 vs Black (so border must contrast vs White),
    // while L < 0.18 already exceeds 4.5:1 vs White (so border must contrast vs Black).
    val matchingExtremeBackdrop = if (ColorContrast.relativeLuminance(colorScheme.surface) >= 0.18) {
        Color(red = 1f, green = 1f, blue = 1f)
    } else {
        Color(red = 0f, green = 0f, blue = 0f)
    }
    return ColorContrast.ensureMinContrastAgainstBoth(
        fg = baseBorder,
        bg1 = colorScheme.surface,
        bg2 = matchingExtremeBackdrop,
        minRatio = chromeFloor,
    )
}

data class HudIconButtonTokens(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
    val borderWidth: Dp,
    val drawExplicitBorder: Boolean,
    val shape: Shape,
)

fun shouldDrawHudIconButtonExplicitBorder(
    surfaceTreatment: SurfaceTreatment,
    glassEnabled: Boolean,
): Boolean = !(surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled)

fun resolveHudIconButtonTokens(
    active: Boolean,
    accent: Color,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean = true,
    recessed: Boolean = false,
): HudIconButtonTokens {
    if (recessed) {
        val recessedColors = colorScheme.hudRecessedOverlayColors(look, glassEnabled = glassEnabled)
        val contentColor = if (active) {
            colorScheme.hudRecessedOverlayContentColor(
                look = look,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.content
        }
        val borderColor = if (active) {
            colorScheme.hudRecessedOverlayBorderColor(
                look = look,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.border
        }
        return HudIconButtonTokens(
            containerColor = recessedColors.surface,
            contentColor = contentColor,
            borderColor = borderColor,
            borderWidth = look.hudOverlayBorderWidth,
            drawExplicitBorder = true,
            shape = look.buttonShape,
        )
    }
    val containerColor = when {
        active -> colorScheme.primaryContainer
        look.surfaceTreatment == SurfaceTreatment.FROSTED && !glassEnabled -> colorScheme.surface.copy(alpha = 1f)
        else -> colorScheme.hudOverlaySurface(look, colorScheme.surface, glassEnabled = glassEnabled)
    }
    val contentColor = if (active) colorScheme.onPrimaryContainer else colorScheme.onSurface
    val baseBorder = resolveHudFloatingButtonBorderColor(
        active = active,
        accent = accent,
        navChrome = look.navChrome,
        colorScheme = if (active) {
            colorScheme.copy(surface = containerColor.copy(alpha = 1f))
        } else {
            colorScheme
        },
        highContrast = look.highContrast,
    )
    val containerOpaque = containerColor.copy(alpha = 1f)
    // Geometric contrast midpoint between pure black and pure white is luminance ~0.18:
    // L >= 0.18 already exceeds 4.5:1 vs Black (so border must contrast vs White),
    // while L < 0.18 already exceeds 4.5:1 vs White (so border must contrast vs Black).
    val extremeBackdrop = if (ColorContrast.relativeLuminance(containerOpaque) >= 0.18) {
        Color(red = 1f, green = 1f, blue = 1f)
    } else {
        Color(red = 0f, green = 0f, blue = 0f)
    }
    val borderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = baseBorder,
        bg1 = containerOpaque,
        bg2 = extremeBackdrop,
        minRatio = look.chromeFloor,
    )
    return HudIconButtonTokens(
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        borderWidth = look.hudOverlayBorderWidth,
        drawExplicitBorder = shouldDrawHudIconButtonExplicitBorder(
            surfaceTreatment = look.surfaceTreatment,
            glassEnabled = glassEnabled,
        ),
        shape = look.buttonShape,
    )
}

/**
 * Shared floating 3D HUD icon button primitive that enforces 48.dp minimum touch targets,
 * pack-native [ResolvedLook.buttonShape], active/inactive overlay fills, and WCAG 2.2 AA
 * (`>= 3.0:1`) edge separation over bright and dark 3D viewports while delegating rim rendering
 * to frosted glass when active.
 */
@Composable
fun ThemedHudIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
    interactionSource: MutableInteractionSource? = null,
    playInteractionSound: Boolean = true,
    recessed: Boolean = false,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val tokens = resolveHudIconButtonTokens(
        active = active,
        accent = accent,
        look = look,
        colorScheme = cs,
        glassEnabled = glassEnabled,
        recessed = recessed,
    )
    val borderModifier = if (tokens.drawExplicitBorder) {
        Modifier.themedBorder(color = tokens.borderColor, width = tokens.borderWidth, shape = tokens.shape)
    } else {
        Modifier
    }
    ThemedFilledTonalIconButton(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(
                minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
            )
            .then(borderModifier),
        enabled = enabled,
        shape = tokens.shape,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = tokens.containerColor,
            contentColor = tokens.contentColor,
        ),
        interactionSource = interactionSource,
        playInteractionSound = playInteractionSound,
        active = active,
        drawBevelRim = !tokens.drawExplicitBorder,
        frostedBorderColor = tokens.borderColor,
        content = content,
    )
}

/**
 * Pure, JVM-testable resolver deriving four-corner [SurfaceCornerRadii] from a non-null
 * [ThemedHudSurface] `shapeOverride`. Returns `null` when [shapeOverride] is `null` (preserving
 * the default `pack.cornerLarge` fallback) or when [shapeOverride] is neither [RectangleShape]
 * nor a [CornerBasedShape].
 */
fun resolveHudSurfaceOverrideCornerRadii(shapeOverride: Shape?): SurfaceCornerRadii? {
    if (shapeOverride == null) return null
    if (shapeOverride == RectangleShape) return SurfaceCornerRadii.Zero
    if (shapeOverride is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shapeOverride.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shapeOverride.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shapeOverride.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shapeOverride.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    return null
}

private val HUD_CHIP_DUAL_RING_SEPARATOR_WIDTH = 1.5.dp

@Composable
fun ThemedHudChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary,
    role: Role = Role.Button,
    selected: Boolean? = null,
    checked: Boolean? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    recessed: Boolean = false,
    allowHairlineTab: Boolean = true,
    showLabel: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedBackdropHost = LocalFrostedBackdropHost.current
    val highContrast = LocalHighContrastEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val chipInteractionSource = remember { MutableInteractionSource() }
    val isStateful = selected != null || checked != null || role == Role.Tab || role == Role.RadioButton
    val isActive = checked ?: selected ?: active
    val densityTokens = resolvedLook.densityTokens
    val displayLabel = when {
        resolvedLook.isCommandPromptChrome && isActive -> "> ${label.uppercase()}"
        pack.uppercaseHeaders -> label.uppercase()
        else -> label
    }
    val effectiveContentDescription = contentDescription
        ?: accessibilityLabel?.takeIf { it.isNotBlank() }
        ?: label.takeIf { (!showLabel || (resolvedLook.isCommandPromptChrome && isActive)) && it.isNotBlank() }
    val semanticsModifier = if (effectiveContentDescription != null || stateDescription != null) {
        Modifier.semantics(mergeDescendants = true) {
            if (effectiveContentDescription != null) this.contentDescription = effectiveContentDescription
            if (stateDescription != null) this.stateDescription = stateDescription
        }
    } else {
        Modifier
    }
    if (showLabel && onLongClick == null && !resolvedLook.chipsEnabled && !recessed && allowHairlineTab && checked == null && (role == Role.Tab || role == Role.RadioButton || selected != null)) {
        val hairlineTokens = resolveHairlineChipTabTokens(
            selected = isActive,
            enabled = enabled,
            look = resolvedLook,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
        val interactionSource = remember { MutableInteractionSource() }
        ThemedHairlineChipTab(
            onClick = onClick,
            label = {
                Text(
                    text = displayLabel,
                    style = LocalTextStyle.current.copy(
                        fontFamily = resolvedLook.hudChipLabelFontFamily,
                        fontWeight = if (isActive) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Medium
                        },
                        letterSpacing = resolvedLook.hudChipLabelLetterSpacing,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (!accessibilityLabel.isNullOrBlank()) Modifier.clearAndSetSemantics {} else Modifier,
                )
            },
            modifier = modifier
                .defaultMinSize(minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = enabled,
                    shape = hairlineTokens.shape,
                    pointerIcon = PointerIcon.Hand,
                    stateTokens = stateTokens,
                    drawBorder = false,
                ),
            selected = isActive,
            enabled = enabled,
            playInteractionSound = playInteractionSound,
            leadingIcon = icon?.let { iconVector ->
                {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = hairlineTokens.contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            },
            interactionSource = interactionSource,
            tokens = hairlineTokens,
            minTouchTarget = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
            horizontalPadding = densityTokens.hudChipHorizontalPadding,
            verticalPadding = densityTokens.menuItemVerticalPadding,
            trailingContent = trailingContent,
            role = role,
            sound = if (role == Role.Tab) UiInteractionSound.TAB_SWITCH else UiInteractionSound.SELECTION_TICK,
            suppressSoundWhenSelected = role == Role.Tab,
            semanticsModifier = semanticsModifier,
        )
        return
    }
    val showStatefulActiveCue = isStateful && isActive
    val resolvedShape: Shape = shape ?: resolvedLook.chipShape
    val recessedColors = if (recessed) {
        cs.hudRecessedOverlayColors(resolvedLook, glassEnabled = glassEnabled)
    } else {
        null
    }
    val (fg, baseBg) = if (recessedColors != null) {
        val recessedFg = if (isActive) {
            cs.hudRecessedOverlayContentColor(
                look = resolvedLook,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.content
        }
        recessedFg to recessedColors.surface
    } else {
        hudChipColors(
            active = isActive,
            accent = accent,
            navChrome = pack.navChrome,
            colorScheme = cs,
            extra = lp,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val activeCueColor = hudChipActiveBorderColor(
        accent = accent,
        navChrome = pack.navChrome,
        colorScheme = cs,
        extra = lp,
        highContrast = highContrast,
    )
    val effectiveBg = if (recessedColors != null) {
        if (enabled) recessedColors.surface else stateTokens.hudDisabledContainerColor
    } else {
        hudChipBackgroundColor(
            pack = pack,
            isActive = isActive,
            enabled = enabled,
            activeBaseBg = baseBg,
            resolvedLook = resolvedLook,
            colorScheme = cs,
            glassEnabled = glassEnabled,
            inFrostedBackdropHost = inFrostedBackdropHost,
            highContrast = highContrast,
            stateTokens = stateTokens,
        )
    }
    val chipBorderColors = if (recessedColors != null) {
        val color = if (showStatefulActiveCue) {
            cs.hudRecessedOverlayBorderColor(
                look = resolvedLook,
                baseColor = accent,
                surfaceBackground = recessedColors.surface,
            )
        } else {
            recessedColors.border
        }
        HudChipBorderColors(borderColor = color)
    } else {
        hudChipBorderColors(
            active = isActive,
            accent = accent,
            navChrome = pack.navChrome,
            colorScheme = cs,
            extra = lp,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val chipBorderColor = chipBorderColors.borderColor
    val border = if (recessedColors != null) {
        resolvedLook.borderStroke(
            color = chipBorderColor,
            width = resolvedLook.hudOverlayBorderWidth,
        )
    } else {
        hudChipBorder(
            showStatefulActiveCue = showStatefulActiveCue,
            navChrome = pack.navChrome,
            resolvedLook = resolvedLook,
            chipBorderColor = chipBorderColor,
            activeCueColor = activeCueColor,
        )
    }
    val disabledBorderColor = when {
        recessedColors != null -> stateTokens.hudDisabledBorderColor
        showStatefulActiveCue && pack.navChrome != NavChrome.TOP_PIVOT -> stateTokens.chipDisabledSelectedBorderColor
        else -> stateTokens.chipDisabledBorderColor
    }
    val effectiveBorder = if (enabled || border == null) {
        border
    } else {
        resolvedLook.borderStroke(
            color = disabledBorderColor,
            width = border.width,
        )
    }
    val separatorColor = chipBorderColors.separatorColor
    val effectiveSeparatorBorder = if (
        enabled &&
        recessedColors == null &&
        (!showStatefulActiveCue || pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) &&
        effectiveBorder != null &&
        separatorColor != null
    ) {
        resolvedLook.borderStroke(
            color = separatorColor,
            width = effectiveBorder.width + HUD_CHIP_DUAL_RING_SEPARATOR_WIDTH,
            enforceContrast = false,
        )
    } else {
        null
    }
    val topPivotBarModifier = if (showStatefulActiveCue && pack.navChrome == NavChrome.TOP_PIVOT) {
        val barHeight = hudChipActiveCueThickness(NavChrome.TOP_PIVOT)
        val barColor = if (enabled) activeCueColor else stateTokens.chipDisabledSelectedBorderColor
        Modifier.drawWithContent {
            drawContent()
            val px = barHeight.toPx()
            drawRect(
                color = barColor,
                topLeft = Offset(0f, size.height - px),
                size = Size(size.width, px),
            )
        }
    } else {
        Modifier
    }
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val hapticClick = {
        if (enabled) {
            performHaptic(
                if (isStateful) {
                    HapticEffect.SELECTION_TICK
                } else {
                    HapticEffect.CHIP_TAP
                },
            )
            if (playInteractionSound) {
                when {
                    checked != null -> LinkpointUiAudio.performToggle(performUiAudio, !checked)
                    role == Role.Tab -> if (!isActive) performUiAudio(UiInteractionSound.TAB_SWITCH)
                    isStateful -> performUiAudio(UiInteractionSound.SELECTION_TICK)
                    else -> performUiAudio(UiInteractionSound.BUTTON_TAP)
                }
            }
            onClick()
        }
    }
    val interactionIndication = LocalIndication.current
    val interactionModifier = when {
        onLongClick != null -> Modifier.audioCombinedClickable(
            onClickLabel = contentDescription?.takeIf { it.isNotBlank() } ?: label,
            enabled = enabled,
            role = role,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            sound = null,
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            onClick = hapticClick,
        )

        checked != null -> Modifier.audioToggleable(
            value = checked,
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            role = if (role == Role.Button) Role.Checkbox else role,
            sound = { null },
            onValueChange = { hapticClick() },
        )

        selected != null || role == Role.Tab || role == Role.RadioButton -> Modifier.audioSelectable(
            selected = isActive,
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            sound = null,
            onClick = hapticClick,
            role = role,
        )

        else -> Modifier.audioClickable(
            interactionSource = chipInteractionSource,
            indication = interactionIndication,
            enabled = enabled,
            sound = null,
            onClick = hapticClick,
            role = role,
        )
    }
    val macAquaChipGel = if (!recessed && pack.navChrome == NavChrome.MAC_AQUA && isActive) {
        resolveMacAquaHudChipGel(
            accent = accent,
            preferredForeground = fg,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
            enabled = enabled,
            highContrast = highContrast,
        )
    } else {
        null
    }
    val effectiveFg = macAquaChipGel?.contentColor
        ?: if (enabled) {
            fg
        } else {
            stateTokens.hudDisabledContentColor
        }
    val skeuomorphChipElevation = if (
        !recessed &&
        pack.navChrome == NavChrome.SKEUOMORPH &&
        enabled &&
        !highContrast &&
        !resolvedLook.highContrast &&
        resolvedLook.cardElevation > 0.dp
    ) {
        if (isActive) {
            (resolvedLook.cardElevation * 0.35f).coerceAtLeast(1.dp)
        } else {
            resolvedLook.cardElevation
        }
    } else {
        0.dp
    }
    val chipBorderPolicy = resolveHudChipBorderPolicy(
        pack = pack,
        isActive = isActive,
        effectiveBorder = effectiveBorder,
        glassEnabled = glassEnabled && !recessed,
        inFrostedBackdropHost = inFrostedBackdropHost,
        highContrast = highContrast,
        separatorBorder = effectiveSeparatorBorder,
    )
    val isFrostedChip = !recessed &&
        resolvedLook.surfaceTreatment == SurfaceTreatment.FROSTED &&
        !isActive &&
        glassEnabled &&
        !inFrostedBackdropHost
    val frostedChipCornerRadii = if (isFrostedChip) {
        resolveHudChipFrostedCornerRadii(pack = pack, shape = resolvedShape)
    } else {
        null
    }
    val frostedChipAlpha = hudChipFrostedGlassAlpha(
        enabled = enabled,
        hudOverlaySurfaceAlpha = resolvedLook.hudOverlaySurfaceAlpha,
    )
    val skinSurfaceModifier = when {
        isFrostedChip -> Modifier

        resolvedLook.retroControlBevel.enabled ->
            Modifier.retroBevelChrome(
                look = resolvedLook,
                polarity = if (enabled) {
                    rememberRetroBevelPolarity(
                        look = resolvedLook,
                        interactionSource = chipInteractionSource,
                        selectedOrChecked = isActive,
                    )
                } else {
                    resolveRetroBevelPolarity(selectedOrChecked = isActive)
                },
            )

        !recessed && pack.navChrome == NavChrome.SKEUOMORPH -> {
            val bevelCornerRadii = resolveHudChipGlossCornerRadii(pack = pack, shape = resolvedShape)
            val bevelRaised = rememberSkeuomorphBevelRaised(
                look = resolvedLook,
                interactionSource = chipInteractionSource,
                selectedOrActive = isActive,
                enabled = enabled,
            )
            Modifier
                .then(
                    if (skeuomorphChipElevation > 0.dp) {
                        Modifier.shadow(
                            elevation = skeuomorphChipElevation,
                            shape = resolvedShape,
                            clip = false,
                        )
                    } else {
                        Modifier
                    },
                )
                .roundedTactileBevel(
                    cornerRadius = bevelCornerRadii.topStart,
                    raised = bevelRaised,
                    drawRim = chipBorderPolicy.modifierBorder == null,
                    cornerRadii = bevelCornerRadii,
                    enabled = enabled,
                )
        }

        macAquaChipGel != null -> Modifier.macAquaGel(
            base = macAquaChipGel.base,
            highlight = macAquaChipGel.highlight,
            cornerRadius = macAquaChipGel.cornerRadius,
        )

        else -> Modifier
    }
    val aeroGlossModifier = if (!recessed && resolvedLook.surfaceTreatment == SurfaceTreatment.GLOSS) {
        val aeroBaseTint = if (isActive) baseBg else cs.surfaceContainerHigh
        val glossCornerRadii = resolveHudChipGlossCornerRadii(pack = pack, shape = resolvedShape)
        Modifier.frutigerAeroGloss(
            cornerRadius = glossCornerRadii.topStart,
            tint = if (enabled) aeroBaseTint else stateTokens.hudDisabledContainerColor.copy(alpha = 1f),
            drawRim = chipBorderPolicy.modifierBorder == null,
            cornerRadii = glossCornerRadii,
        )
    } else {
        Modifier
    }
    val drawInteractiveBorder = pack.navChrome != NavChrome.TOP_PIVOT &&
        !resolvedLook.retroControlBevel.enabled &&
        !resolvedLook.usesRetroBevelChrome() &&
        !resolvedLook.usesSkeuomorphTactileBevel()

    CompositionLocalProvider(LocalFocusRingShape provides resolvedShape) {
        ThemedFrostedGlassHost(
            active = isFrostedChip,
            cornerRadius = frostedChipCornerRadii?.topStart ?: 22.dp,
            glassAlpha = frostedChipAlpha,
            refractionStrength = 0.8f,
            containerTint = cs.surfaceContainerHigh,
            rawContentColor = effectiveFg,
            borderColor = chipBorderPolicy.rimBorderColor,
            rimWidth = chipBorderPolicy.rimBorderWidth,
            cornerRadii = frostedChipCornerRadii,
            modifier = modifier
                .linkpointBringIntoViewOnFocus(enabled = LocalInsideHorizontalScrollStrip.current)
                .then(semanticsModifier)
                .then(interactionModifier)
                .minimumInteractiveComponentSize()
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .then(skinSurfaceModifier),
        ) {
            val chipFg = if (isFrostedChip) LocalContentColor.current else effectiveFg
            Row(
                modifier = Modifier
                    .clip(resolvedShape)
                    .then(aeroGlossModifier)
                    .then(
                        if (effectiveBg != Color.Transparent) {
                            Modifier.background(effectiveBg, resolvedShape)
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        chipBorderPolicy.modifierBorder?.let { modifierBorder ->
                            val separatorBorder = chipBorderPolicy.separatorBorder
                            if (separatorBorder != null) {
                                // Modifier.border draws after drawContent(), so the outer stroke comes
                                // first in the chain and paints over the outer half of the wider inner
                                // separator stroke (matching lcarsActivePrimaryBorderModifier).
                                Modifier
                                    .themedBorder(
                                        border = modifierBorder,
                                        shape = resolvedShape,
                                        enforceContrast = false,
                                    )
                                    .themedBorder(
                                        border = separatorBorder,
                                        shape = resolvedShape,
                                        enforceContrast = false,
                                    )
                            } else {
                                Modifier.themedBorder(border = modifierBorder, shape = resolvedShape)
                            }
                        } ?: Modifier,
                    )
                    .then(topPivotBarModifier)
                    .themedInteractiveState(
                        interactionSource = chipInteractionSource,
                        enabled = enabled,
                        shape = resolvedShape,
                        pointerIcon = PointerIcon.Hand,
                        stateTokens = stateTokens,
                        borderWidth = resolvedLook.controlBorderWidth,
                        drawBorder = drawInteractiveBorder,
                    )
                    .padding(
                        horizontal = densityTokens.hudChipHorizontalPadding,
                        vertical = densityTokens.menuItemVerticalPadding,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    densityTokens.hudChipIconGap,
                    Alignment.CenterHorizontally,
                ),
            ) {
                if (pack.navChrome == NavChrome.WINAMP_CLASSIC) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(resolvedLook.hudStatusIndicatorShape)
                            .background(
                                when {
                                    isActive -> chipFg
                                    enabled -> stateTokens.switchUncheckedLedIndicatorColor
                                    else -> stateTokens.hudDisabledBorderColor
                                },
                            ),
                    )
                }
                if (showStatefulActiveCue && showLabel) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier.size(14.dp),
                    )
                } else if (icon != null) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier.size(if (showLabel) 16.dp else 20.dp),
                    )
                } else if (showStatefulActiveCue) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier.size(14.dp),
                    )
                }
                if (showLabel) {
                    Text(
                        text = displayLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = resolvedLook.hudChipLabelFontFamily,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                            letterSpacing = resolvedLook.hudChipLabelLetterSpacing,
                        ),
                        color = chipFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .then(if (trailingContent != null) Modifier.weight(1f, fill = false) else Modifier)
                            .then(if (!accessibilityLabel.isNullOrBlank()) Modifier.clearAndSetSemantics {} else Modifier),
                    )
                }
                if (trailingContent != null) {
                    CompositionLocalProvider(LocalContentColor provides chipFg) {
                        trailingContent()
                    }
                }
            }
        }
    }
}

/**
 * Shared theme-adapted HUD chip for toggling global master audio mute in the 3D viewport toolbar.
 * Exposes `Role.Switch`, `"Mute world audio"`, and `"Muted"` / `"Unmuted"` `stateDescription`
 * while preserving >= 48.dp touch target height and palette-safe contrast via [ThemedHudChip].
 */
@Composable
fun AudioMuteHudChip(
    muted: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val performUiAudio = rememberUiAudioPerformer()
    ThemedHudChip(
        label = stringResource(if (muted) ViewerResourceBridge.stringResByName("shell_chrome_audio_off", "Audio Off") else ViewerResourceBridge.stringResByName("shell_chrome_audio_on", "Audio On")),
        icon = if (muted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
        active = !muted,
        accent = if (muted) cs.error else cs.primary,
        role = Role.Switch,
        checked = muted,
        contentDescription = viewerStringResource("shell_master_audio_mute_label", "Mute world audio"),
        stateDescription = AccessibleControlsDefaults.masterAudioMuteStateDescription(
            muted,
            viewerStringResource("shell_master_audio_mute_state_muted", "Muted"),
            viewerStringResource("shell_master_audio_mute_state_unmuted", "Unmuted"),
        ),
        playInteractionSound = false,
        onClick = {
            LinkpointUiAudio.performToggle(performUiAudio, muted)
            onToggle()
        },
        modifier = modifier.defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT),
    )
}
