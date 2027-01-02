package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.cyberpunkChamferShape

internal fun cyberpunkPanelLeadingBarShape(): CutCornerShape = cyberpunkChamferShape(1.5.dp)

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
    inFrostedHost: Boolean = false,
    inAeroGlossHost: Boolean = false,
): HudSurfaceBorderPolicy {
    val usesFrostedShader = resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = hasContainerColorOverride,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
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
            (baseTreatment == SurfaceTreatment.FROSTED && (hasContainerColorOverride || !glassEnabled || highContrast || inFrostedHost)) ||
            (baseTreatment == SurfaceTreatment.GLOSS && (highContrast || inAeroGlossHost))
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
    val shimmer = LocalLinkpoint.current.shimmer
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    return remember(metallic, shimmer, accentColor, reducedMotion, highContrast, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = accentColor,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            surfaceBackground = surfaceBackground,
            shimmer = shimmer,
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
    paintPorcelainBaseFill: Boolean = false,
    allowFrostedBackdropInHost: Boolean = false,
): Modifier {
    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
    val inFrostedHost = !allowFrostedBackdropInHost && LocalFrostedBackdropHost.current
    val inAeroGlossHost = !allowFrostedBackdropInHost && LocalAeroGlossHost.current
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
        paintPorcelainBaseFill = paintPorcelainBaseFill,
        inFrostedHost = inFrostedHost,
        inAeroGlossHost = inAeroGlossHost,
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
    paintPorcelainBaseFill: Boolean = false,
    inFrostedHost: Boolean = false,
    inAeroGlossHost: Boolean = false,
): Modifier {
    val treatmentModifier = when (
        resolveChromeSurfaceDecorationKind(
            pack = pack,
            hasContainerColorOverride = containerColorOverride != null,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
            inFrostedHost = inFrostedHost,
            inAeroGlossHost = inAeroGlossHost,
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
            val porcelainContainerColor = when {
                containerColorOverride != null && containerColorOverride != Color.Transparent ->
                    containerColorOverride

                artDecoSurfaceBackground != null && artDecoSurfaceBackground != Color.Transparent ->
                    artDecoSurfaceBackground

                frameContainerColor != null && frameContainerColor != Color.Transparent ->
                    frameContainerColor

                else -> colorScheme.surfaceContainerLow
            }
            macAquaPorcelainSurface(
                cornerRadius = porcelainCornerRadius,
                bottomCornerRadius = bottomCornerRadius ?: porcelainCornerRadius,
                cornerRadii = cornerRadii,
                containerColor = porcelainContainerColor,
                paintBaseFill = paintPorcelainBaseFill,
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
            highContrast = highContrast,
        )

        SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS -> {
            val frameColors = resolveCyberpunkTacticalFrameColors(
                accentColor = accentColor,
                containerColor = frameContainerColor
                    ?: artDecoSurfaceBackground
                    ?: containerColorOverride
                    ?: colorScheme.surfaceContainerLow,
                colorScheme = colorScheme,
                topSurfaceColor = topSurfaceColor,
                highContrast = highContrast,
            )
            treatmentModifier.cyberpunkCornerTicks(
                color = frameColors.bottomBorderColor,
                topColor = frameColors.topBorderColor,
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

        PanelLeadingBadge.STARGATE_CHEVRON -> StargateChevronBadge(
            accentColor = accentColor,
            surfaceBackground = LocalThemedSurfaceBackdropColor.current ?: MaterialTheme.colorScheme.surfaceContainerLow,
            testTag = "panel_leading_stargate_chevron",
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
                    .clip(cyberpunkPanelLeadingBarShape())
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

data class ArtDecoPanelDividerInputs(
    val fallbackAccent: Color,
    val surfaceBackground: Color,
)

/**
 * Resolves the fallback accent and opaque reference surface passed to [ArtDecoRuleHeaderDivider]
 * from [PanelChromeStyle] so custom panel accents are preserved and contrast calibration never
 * runs against a translucent panel envelope.
 */
fun resolveArtDecoPanelDividerInputs(
    style: PanelChromeStyle,
    colorScheme: ColorScheme,
): ArtDecoPanelDividerInputs {
    val fallbackAccent = if (style.leadingBadgeColor != Color.Unspecified) {
        style.leadingBadgeColor
    } else {
        colorScheme.primary
    }
    val rawSurface = if (style.containerColor != Color.Unspecified && style.containerColor.alpha > 0f) {
        style.containerColor
    } else {
        colorScheme.surfaceContainerLow
    }
    return ArtDecoPanelDividerInputs(
        fallbackAccent = fallbackAccent,
        surfaceBackground = rawSurface.copy(alpha = 1f),
    )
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
            val dividerInputs = resolveArtDecoPanelDividerInputs(
                style = style,
                colorScheme = MaterialTheme.colorScheme,
            )
            ArtDecoRuleHeaderDivider(
                modifier = Modifier.testTag("panel_art_deco_rule_divider"),
                metallic = LocalLinkpoint.current.metallic,
                fallbackAccent = dividerInputs.fallbackAccent,
                showSteppedTicks = true,
                surfaceBackground = dividerInputs.surfaceBackground,
            )
        }

        PanelDividerStyle.STARGATE_TACTICAL_RULE -> {
            val panelBg = if (style.containerColor.alpha > 0f) {
                style.containerColor
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
            StargateTacticalRuleDivider(
                modifier = Modifier.testTag("panel_stargate_tactical_rule_divider"),
                accentColor = style.leadingBadgeColor,
                surfaceBackground = panelBg,
            )
        }

        PanelDividerStyle.PIP_BOY_TELEMETRY_RULE -> {
            val panelBg = if (style.containerColor.alpha > 0f) {
                style.containerColor
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
            val accent = if (style.leadingBadgeColor != Color.Unspecified) {
                style.leadingBadgeColor
            } else {
                MaterialTheme.colorScheme.primary
            }
            PipBoyHeaderTelemetryRule(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .testTag("panel_pipboy_telemetry_rule_divider")
                    .clearAndSetSemantics {},
                accentColor = accent,
                surfaceBackground = panelBg,
            )
        }
    }
}
