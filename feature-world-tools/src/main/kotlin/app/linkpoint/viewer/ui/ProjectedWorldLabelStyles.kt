package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossBase
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroOuterRimColor
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlin.math.ceil

const val HOVER_TEXT_PILL_ALPHA: Float = 0.82f
const val NAMEPLATE_PILL_ALPHA: Float = 0.86f
internal const val COMMAND_PROMPT_MIN_CHAT_BUBBLE_OPACITY: Float = 0.60f
const val PROJECTED_LABEL_TEXT_CACHE_SIZE: Int = 128
const val HOVER_TEXT_COLOR_CACHE_MAX_ENTRIES: Int = 128

data class ProjectedWorldLabelFrameStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val nameplateFill: Color,
    val hoverFill: Color,
    val borderColor: Color,
    val borderWidthDp: Dp,
    val chamferCutDp: Dp,
    val bubbleCornerDp: Dp = 0.dp,
    val nameplateCornerDp: Dp = 0.dp,
    val hoverCornerDp: Dp = 0.dp,
    val useAeroGloss: Boolean = false,
    val aeroAccent: Color = Color.Unspecified,
    val aeroHighlight: Color = Color.Unspecified,
    val useFrostedGlass: Boolean = false,
    val frostedHighlight: Color = Color.Unspecified,
    val frostedIsLight: Boolean = false,
    val useAquaPorcelain: Boolean = false,
    val aquaHighlight: Color = Color.Unspecified,
    val aquaShadow: Color = Color.Unspecified,
    val aquaIsLight: Boolean = false,
    val nameplateEnvelope: List<Color> = emptyList(),
    val hoverEnvelope: List<Color> = emptyList(),
    val chamferMode: ChamferMode = ChamferMode.NONE,
    val surfaceCornerFrame: SurfaceCornerFrame = SurfaceCornerFrame.NONE,
    val cornerFrameAccentColor: Color = Color.Unspecified,
)

fun resolveProjectedWorldLabelFrameStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors,
    glassEnabled: Boolean = true,
): ProjectedWorldLabelFrameStyle {
    val effectiveGlassEnabled = glassEnabled && !look.highContrast
    val nameplateAlpha = resolveProjectedOverlaySurfaceAlpha(look, glassEnabled, NAMEPLATE_PILL_ALPHA)
    val hoverAlpha = resolveProjectedOverlaySurfaceAlpha(look, glassEnabled, HOVER_TEXT_PILL_ALPHA)
    return when {
        layout.look.card == CardStyle.CHAMFER || look.look.card == CardStyle.CHAMFER -> {
            val nameplateFill = resolveProjectedOverlaySurfaceColor(
                baseColor = look.panelSurface,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = NAMEPLATE_PILL_ALPHA,
            )
            val hoverFill = resolveProjectedOverlaySurfaceColor(
                baseColor = look.panelSurface,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = HOVER_TEXT_PILL_ALPHA,
            )
            val rawBorder = (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder
            val borderBackgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                resolveProjectedOverlayBackdropEnvelope(hoverFill)
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.CHAMFER,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = resolveProjectedOverlayBorderColor(
                    rawBorder = rawBorder,
                    backgrounds = borderBackgrounds,
                    minRatio = look.chromeFloor,
                ),
                borderWidthDp = look.panelBorder?.width ?: look.controlBorderWidth,
                chamferCutDp = layout.cornerSmall.coerceAtLeast(4.dp),
                bubbleCornerDp = 0.dp,
                nameplateCornerDp = 0.dp,
                hoverCornerDp = 0.dp,
                chamferMode = resolveHudOverlayChamferMode(layout, look),
            )
        }

        layout.collapsesToZeroCornerRadius -> {
            val nameplateFill = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainer,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = NAMEPLATE_PILL_ALPHA,
            )
            val hoverFill = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainer,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = HOVER_TEXT_PILL_ALPHA,
            )
            val borderBackgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                resolveProjectedOverlayBackdropEnvelope(hoverFill)
            val borderAlpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f
            val borderColor = if (look.highContrast || look.hudOverlaySurfaceAlpha >= 1f) {
                resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    backgrounds = borderBackgrounds,
                    minRatio = look.chromeFloor,
                ).copy(alpha = borderAlpha)
            } else {
                extraColors.trackOutline.copy(alpha = borderAlpha)
            }
            val surfaceCornerFrame = if (look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.ART_DECO_STEPPED_FRAME) {
                SurfaceCornerFrame.ART_DECO_STEPPED_FRAME
            } else {
                SurfaceCornerFrame.NONE
            }
            val cornerFrameAccentColor = if (surfaceCornerFrame == SurfaceCornerFrame.ART_DECO_STEPPED_FRAME) {
                resolveProjectedOverlayBorderColor(
                    rawBorder = colorScheme.primary,
                    backgrounds = borderBackgrounds,
                    minRatio = look.chromeFloor,
                )
            } else {
                Color.Unspecified
            }
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.SHARP,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = borderColor,
                borderWidthDp = look.controlBorderWidth,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 0.dp,
                nameplateCornerDp = 0.dp,
                hoverCornerDp = 0.dp,
                surfaceCornerFrame = surfaceCornerFrame,
                cornerFrameAccentColor = cornerFrameAccentColor,
            )
        }

        look.isCommandPromptChrome -> {
            val nameplateFill = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainer,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = NAMEPLATE_PILL_ALPHA,
            )
            val hoverFill = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainer,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = HOVER_TEXT_PILL_ALPHA,
            )
            val rawBorder = (look.viewportOverlayBorder?.brush as? SolidColor)?.value ?: look.controlBorder
            val borderAlpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f
            val borderColor = resolveProjectedOverlayBorderColor(
                rawBorder = rawBorder,
                backgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                    resolveProjectedOverlayBackdropEnvelope(hoverFill),
                minRatio = look.chromeFloor,
                borderAlpha = borderAlpha,
            )
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = borderColor,
                borderWidthDp = look.viewportOverlayBorder?.width ?: look.controlBorderWidth,
                chamferCutDp = 0.dp,
                bubbleCornerDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 12.dp),
                nameplateCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 18.dp),
                hoverCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 16.dp),
            )
        }

        layout.isSharpCorners -> {
            val nameplateFill = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainer,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = NAMEPLATE_PILL_ALPHA,
            )
            val hoverFill = resolveProjectedOverlaySurfaceColor(
                baseColor = colorScheme.surfaceContainer,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = HOVER_TEXT_PILL_ALPHA,
            )
            val borderColor = if (look.highContrast) {
                resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    backgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                        resolveProjectedOverlayBackdropEnvelope(hoverFill),
                    minRatio = look.chromeFloor,
                )
            } else {
                extraColors.trackOutline.copy(alpha = if (effectiveGlassEnabled) 0.90f else 1f)
            }
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = borderColor,
                borderWidthDp = if (look.highContrast) look.controlBorderWidth else 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 12.dp),
                nameplateCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 18.dp),
                hoverCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 16.dp),
            )
        }

        look.surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val aeroColors = resolveFrutigerAeroGlossColors(colorScheme, extraColors)
            val nameplateBase = resolveFrutigerAeroGlossBase(
                base = colorScheme.surfaceContainer.copy(alpha = NAMEPLATE_PILL_ALPHA),
                glassEnabled = effectiveGlassEnabled,
            )
            val hoverBase = resolveFrutigerAeroGlossBase(
                base = colorScheme.surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA),
                glassEnabled = effectiveGlassEnabled,
            )
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateBase,
                hoverFill = hoverBase,
                borderColor = resolveFrutigerAeroOuterRimColor(nameplateBase, aeroColors.accent),
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 12.dp,
                nameplateCornerDp = 18.dp,
                hoverCornerDp = 16.dp,
                useAeroGloss = true,
                aeroAccent = aeroColors.accent,
                aeroHighlight = aeroColors.highlight,
            )
        }

        look.surfaceTreatment == SurfaceTreatment.FROSTED -> {
            val nameplateTokens = resolveLiquidGlassCanvasTokens(
                baseTint = colorScheme.surfaceContainer,
                look = look,
                colorScheme = colorScheme,
                extraColors = extraColors,
                glassEnabled = effectiveGlassEnabled,
                alpha = NAMEPLATE_PILL_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                rimBorderBaseColor = look.liquidGlassRimBorder,
            )
            val hoverTokens = resolveLiquidGlassCanvasTokens(
                baseTint = colorScheme.surfaceContainer,
                look = look,
                colorScheme = colorScheme,
                extraColors = extraColors,
                glassEnabled = effectiveGlassEnabled,
                alpha = HOVER_TEXT_PILL_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                rimBorderBaseColor = look.liquidGlassRimBorder,
            )
            val combinedBorder = resolveProjectedOverlayBorderColor(
                rawBorder = look.liquidGlassRimBorder,
                backgrounds = nameplateTokens.compositeEnvelope + hoverTokens.compositeEnvelope,
                minRatio = look.chromeFloor,
            )
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateTokens.fillTint,
                hoverFill = hoverTokens.fillTint,
                borderColor = combinedBorder,
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 12.dp,
                nameplateCornerDp = 18.dp,
                hoverCornerDp = 16.dp,
                useFrostedGlass = effectiveGlassEnabled,
                frostedHighlight = nameplateTokens.highlight,
                frostedIsLight = nameplateTokens.isLight,
                nameplateEnvelope = nameplateTokens.compositeEnvelope,
                hoverEnvelope = hoverTokens.compositeEnvelope,
            )
        }

        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> {
            val porcelainHighlight = if (extraColors.isLight) colorScheme.surfaceContainerLowest else extraColors.specularHighlight
            val nameplateGel = resolveMacAquaGelStyle(
                containerColor = colorScheme.surfaceContainer.copy(alpha = nameplateAlpha),
                primary = colorScheme.primary,
                scrim = colorScheme.scrim,
                specularHighlight = extraColors.specularHighlight,
                foreground = colorScheme.onSurface,
                alternateForeground = colorScheme.onPrimaryContainer,
                minContrastRatio = look.textFloor,
            )
            val aquaHoverAlpha = if (effectiveGlassEnabled) maxOf(hoverAlpha, NAMEPLATE_PILL_ALPHA) else 1f
            val hoverGel = resolveMacAquaGelStyle(
                containerColor = colorScheme.surfaceContainer.copy(alpha = aquaHoverAlpha),
                primary = colorScheme.primary,
                scrim = colorScheme.scrim,
                specularHighlight = extraColors.specularHighlight,
                foreground = colorScheme.onSurface,
                alternateForeground = colorScheme.onPrimaryContainer,
                minContrastRatio = look.textFloor,
            )
            val nameplateFill = if (effectiveGlassEnabled) nameplateGel.base else nameplateGel.base.copy(alpha = 1f)
            val hoverFill = if (effectiveGlassEnabled) hoverGel.base else hoverGel.base.copy(alpha = 1f)
            val nameplateEnvelope = resolveMacAquaPorcelainEnvelope(
                fill = nameplateFill,
                highlight = porcelainHighlight,
                shadow = colorScheme.scrim,
                specularPeak = nameplateGel.specularPeakSurface,
                isLight = extraColors.isLight,
                glassEnabled = effectiveGlassEnabled,
            )
            val hoverEnvelope = resolveMacAquaPorcelainEnvelope(
                fill = hoverFill,
                highlight = porcelainHighlight,
                shadow = colorScheme.scrim,
                specularPeak = hoverGel.specularPeakSurface,
                isLight = extraColors.isLight,
                glassEnabled = effectiveGlassEnabled,
            )
            val combinedBorder = resolveProjectedOverlayBorderColor(
                rawBorder = colorScheme.outline,
                backgrounds = nameplateEnvelope + hoverEnvelope,
                minRatio = look.chromeFloor,
            )
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = combinedBorder,
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 12.dp,
                nameplateCornerDp = 18.dp,
                hoverCornerDp = 16.dp,
                useAquaPorcelain = true,
                aquaHighlight = porcelainHighlight,
                aquaShadow = colorScheme.scrim,
                aquaIsLight = extraColors.isLight,
                nameplateEnvelope = nameplateEnvelope,
                hoverEnvelope = hoverEnvelope,
            )
        }

        else -> {
            val nameplateFill = colorScheme.surfaceContainer.copy(alpha = nameplateAlpha)
            val hoverFill = colorScheme.surfaceContainer.copy(alpha = hoverAlpha)
            val borderColor = if (look.highContrast) {
                resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    backgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                        resolveProjectedOverlayBackdropEnvelope(hoverFill),
                    minRatio = look.chromeFloor,
                )
            } else {
                extraColors.trackOutline.copy(alpha = if (effectiveGlassEnabled) 0.90f else 1f)
            }
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = borderColor,
                borderWidthDp = if (look.highContrast) look.controlBorderWidth else 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 12.dp,
                nameplateCornerDp = 18.dp,
                hoverCornerDp = 16.dp,
            )
        }
    }
}

/**
 * Pure, JVM-testable resolved fill, border, and text colors for overhead chat bubbles and
 * 3D voice caption bubbles in [ProjectedWorldLabelOverlay].
 */
data class ProjectedBubbleChromeColors(
    val chatBubbleBaseFill: Color,
    val voiceBubbleBaseFill: Color,
    val chatBubbleBorderBaseColor: Color,
    val voiceBubbleLiveBorderColor: Color,
    val voiceBubbleRecentBorderColor: Color,
    val chatBubbleTextColor: Color,
    val voiceBubbleTextColor: Color,
    val chatBubbleEnvelope: List<Color> = emptyList(),
    val voiceBubbleEnvelope: List<Color> = emptyList(),
)

fun resolveProjectedBubbleChromeColors(
    frameStyle: ProjectedWorldLabelFrameStyle,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors,
    look: ResolvedLook,
    clampedBubbleOpacity: Float,
    glassEnabled: Boolean = true,
): ProjectedBubbleChromeColors {
    val effectiveGlassEnabled = glassEnabled && !look.highContrast
    val aeroHighlightOrNull = if (frameStyle.useAeroGloss) frameStyle.aeroHighlight else null
    val voiceOpacity = maxOf(clampedBubbleOpacity, 0.88f)
    val chatOpacity = if (look.isCommandPromptChrome) {
        maxOf(clampedBubbleOpacity, COMMAND_PROMPT_MIN_CHAT_BUBBLE_OPACITY)
    } else {
        clampedBubbleOpacity
    }
    val effectiveChatOpacity = resolveProjectedOverlaySurfaceAlpha(look, glassEnabled, chatOpacity)
    val effectiveVoiceOpacity = resolveProjectedOverlaySurfaceAlpha(look, glassEnabled, voiceOpacity)
    val chatTokens = if (frameStyle.useFrostedGlass && effectiveGlassEnabled) {
        resolveLiquidGlassCanvasTokens(
            baseTint = colorScheme.surfaceContainer,
            look = look,
            colorScheme = colorScheme,
            extraColors = extraColors,
            glassEnabled = true,
            alpha = clampedBubbleOpacity,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rimBorderBaseColor = look.liquidGlassRimBorder,
        )
    } else {
        null
    }
    val voiceTokens = if (frameStyle.useFrostedGlass && effectiveGlassEnabled) {
        resolveLiquidGlassCanvasTokens(
            baseTint = colorScheme.surfaceContainer,
            look = look,
            colorScheme = colorScheme,
            extraColors = extraColors,
            glassEnabled = true,
            alpha = voiceOpacity,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rimBorderBaseColor = look.liquidGlassRimBorder,
        )
    } else {
        null
    }

    val chatAquaGel = if (frameStyle.useAquaPorcelain) {
        resolveMacAquaGelStyle(
            containerColor = colorScheme.surfaceContainer.copy(alpha = effectiveChatOpacity),
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extraColors.specularHighlight,
            foreground = colorScheme.onSurface,
            alternateForeground = colorScheme.onPrimaryContainer,
            minContrastRatio = look.textFloor,
        )
    } else {
        null
    }
    val voiceAquaGel = if (frameStyle.useAquaPorcelain) {
        resolveMacAquaGelStyle(
            containerColor = colorScheme.surfaceContainer.copy(alpha = effectiveVoiceOpacity),
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extraColors.specularHighlight,
            foreground = colorScheme.onSurface,
            alternateForeground = colorScheme.onPrimaryContainer,
            minContrastRatio = look.textFloor,
        )
    } else {
        null
    }

    val chatBubbleBaseFill = when {
        chatAquaGel != null -> if (effectiveGlassEnabled) chatAquaGel.base else chatAquaGel.base.copy(alpha = 1f)

        !effectiveGlassEnabled -> colorScheme.surfaceContainer.copy(alpha = 1f)

        frameStyle.useAeroGloss -> resolveFrutigerAeroGlossBase(
            colorScheme.surfaceContainer.copy(alpha = clampedBubbleOpacity),
            glassEnabled = true,
        )

        chatTokens != null -> chatTokens.fillTint

        else -> colorScheme.surfaceContainer.copy(alpha = effectiveChatOpacity)
    }
    val voiceBubbleBaseFill = when {
        voiceAquaGel != null -> if (effectiveGlassEnabled) voiceAquaGel.base else voiceAquaGel.base.copy(alpha = 1f)

        !effectiveGlassEnabled -> colorScheme.surfaceContainer.copy(alpha = 1f)

        frameStyle.useAeroGloss -> resolveFrutigerAeroGlossBase(
            colorScheme.surfaceContainer.copy(alpha = voiceOpacity),
            glassEnabled = true,
        )

        voiceTokens != null -> voiceTokens.fillTint

        else -> colorScheme.surfaceContainer.copy(alpha = effectiveVoiceOpacity)
    }

    val chatAquaEnvelope = if (chatAquaGel != null) {
        resolveMacAquaPorcelainEnvelope(
            fill = chatBubbleBaseFill,
            highlight = frameStyle.aquaHighlight,
            shadow = frameStyle.aquaShadow,
            specularPeak = chatAquaGel.specularPeakSurface,
            isLight = frameStyle.aquaIsLight,
            glassEnabled = effectiveGlassEnabled,
        )
    } else {
        emptyList()
    }
    val voiceAquaEnvelope = if (voiceAquaGel != null) {
        resolveMacAquaPorcelainEnvelope(
            fill = voiceBubbleBaseFill,
            highlight = frameStyle.aquaHighlight,
            shadow = frameStyle.aquaShadow,
            specularPeak = voiceAquaGel.specularPeakSurface,
            isLight = frameStyle.aquaIsLight,
            glassEnabled = effectiveGlassEnabled,
        )
    } else {
        emptyList()
    }

    val chatBubbleBorderBaseColor = when {
        frameStyle.cornerStyle == HudOverlayCornerStyle.CHAMFER -> resolveProjectedOverlayBorderColor(
            rawBorder = frameStyle.borderColor,
            fillColor = chatBubbleBaseFill,
            minRatio = look.chromeFloor,
        )

        frameStyle.useAeroGloss -> frameStyle.borderColor

        chatTokens != null -> chatTokens.rimBorderColor

        chatAquaEnvelope.isNotEmpty() -> resolveProjectedOverlayBorderColor(
            rawBorder = colorScheme.outline,
            backgrounds = chatAquaEnvelope,
            minRatio = look.chromeFloor,
        )

        look.isCommandPromptChrome -> resolveProjectedOverlayBorderColor(
            rawBorder = frameStyle.borderColor.copy(alpha = 1f),
            fillColor = chatBubbleBaseFill,
            minRatio = look.chromeFloor,
            borderAlpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f,
        )

        look.highContrast || look.hudOverlaySurfaceAlpha >= 1f -> resolveProjectedOverlayBorderColor(
            rawBorder = extraColors.trackOutline,
            fillColor = chatBubbleBaseFill,
            minRatio = look.chromeFloor,
        ).copy(alpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f)

        else -> extraColors.trackOutline.copy(
            alpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f,
        )
    }

    val resolvedChatEnvelope = when {
        chatTokens != null -> chatTokens.compositeEnvelope
        chatAquaEnvelope.isNotEmpty() -> chatAquaEnvelope
        else -> emptyList()
    }
    val resolvedVoiceEnvelope = when {
        voiceTokens != null -> voiceTokens.compositeEnvelope
        voiceAquaEnvelope.isNotEmpty() -> voiceAquaEnvelope
        else -> emptyList()
    }

    val voiceBorderBackgrounds = resolveProjectedOverlayBackdropEnvelope(
        fillColor = voiceBubbleBaseFill,
        aeroHighlight = aeroHighlightOrNull,
        overrideEnvelope = resolvedVoiceEnvelope,
    )
    val voiceBubbleLiveBorderColor = resolveProjectedOverlayBorderColor(
        rawBorder = colorScheme.primary,
        backgrounds = voiceBorderBackgrounds,
        minRatio = look.chromeFloor,
    )
    val voiceBubbleRecentBorderColor = resolveProjectedOverlayBorderColor(
        rawBorder = when {
            voiceTokens != null -> look.liquidGlassRimBorder
            voiceAquaEnvelope.isNotEmpty() -> colorScheme.outline
            look.isCommandPromptChrome -> frameStyle.borderColor.copy(alpha = 1f)
            else -> extraColors.trackOutline
        },
        backgrounds = voiceBorderBackgrounds,
        minRatio = look.chromeFloor,
    )

    val textBase = if (frameStyle.useFrostedGlass && effectiveGlassEnabled) look.liquidGlassForeground else colorScheme.onSurface
    val chatBubbleTextColor = resolveNameplateTextColor(
        rawColor = textBase,
        pillFill = chatBubbleBaseFill,
        aeroHighlight = aeroHighlightOrNull,
        frostedEnvelope = resolvedChatEnvelope,
        minRatio = look.textFloor,
    )
    val voiceBubbleTextColor = resolveNameplateTextColor(
        rawColor = textBase,
        pillFill = voiceBubbleBaseFill,
        aeroHighlight = aeroHighlightOrNull,
        frostedEnvelope = resolvedVoiceEnvelope,
        minRatio = look.textFloor,
    )
    return ProjectedBubbleChromeColors(
        chatBubbleBaseFill = chatBubbleBaseFill,
        voiceBubbleBaseFill = voiceBubbleBaseFill,
        chatBubbleBorderBaseColor = chatBubbleBorderBaseColor,
        voiceBubbleLiveBorderColor = voiceBubbleLiveBorderColor,
        voiceBubbleRecentBorderColor = voiceBubbleRecentBorderColor,
        chatBubbleTextColor = chatBubbleTextColor,
        voiceBubbleTextColor = voiceBubbleTextColor,
        chatBubbleEnvelope = resolvedChatEnvelope,
        voiceBubbleEnvelope = resolvedVoiceEnvelope,
    )
}

/**
 * Bounded LRU cache mapping raw LSL/HUD hover text ARGB ints to contrast-resolved
 * Compose [Color] values for a fixed ([pillFill], [minRatio]) pair.
 *
 * Keyed per `(hoverFill, look.textFloor)` via `remember(...)` so theme, palette, or High Contrast
 * switches immediately start with a fresh cache, while animated `llSetText` scripts cycling
 * through many colors stay bounded to [maxEntries] entries.
 */
class HoverTextColorCache(
    private val pillFill: Color,
    private val maxEntries: Int = HOVER_TEXT_COLOR_CACHE_MAX_ENTRIES,
    private val aeroHighlight: Color? = null,
    private val frostedEnvelope: List<Color> = emptyList(),
    private val minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    private val resolver: (Int, Color) -> Color = { argb, fill ->
        resolveHoverTextColor(argb, fill, aeroHighlight, frostedEnvelope, minRatio)
    },
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive, got $maxEntries" }
    }

    private val entries = object : LinkedHashMap<Int, Color>(
        minOf(maxEntries, 32),
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Color>?): Boolean = size > maxEntries
    }

    val size: Int
        get() = entries.size

    fun resolve(textColorArgb: Int): Color {
        val alphaByte = (textColorArgb ushr 24) and 0xFF
        if (alphaByte == 0) return Color.Transparent
        entries[textColorArgb]?.let { return it }
        val resolved = resolver(textColorArgb, pillFill)
        entries[textColorArgb] = resolved
        return resolved
    }
}

/**
 * Resolves an avatar nameplate text color so it achieves at least [minRatio]
 * (`4.5:1` standard, `7.0:1` High Contrast) contrast against [pillFill] under worst-case
 * pure-black and pure-white 3D scene bleed-through (plus peak Frutiger Aero gloss compositing
 * when [aeroHighlight] is non-null, or the full Liquid Glass [frostedEnvelope] when non-empty).
 */
fun resolveNameplateTextColor(
    rawColor: Color,
    pillFill: Color,
    aeroHighlight: Color? = null,
    frostedEnvelope: List<Color> = emptyList(),
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = resolveProjectedOverlayTextColor(
    rawColor = rawColor,
    fillColor = pillFill,
    minRatio = minRatio,
    aeroHighlight = aeroHighlight,
    overrideEnvelope = frostedEnvelope,
)

/**
 * Resolves an LSL/HUD hover text ARGB color so that it achieves at least [minRatio]
 * (`4.5:1` standard, `7.0:1` High Contrast) contrast against [pillFill] even under
 * worst-case 3D scene bleed-through (pure black or pure white behind the pill,
 * plus peak Frutiger Aero gloss compositing when [aeroHighlight] is non-null or
 * the full Liquid Glass [frostedEnvelope] when non-empty),
 * preserving the original hue and translucency whenever legible.
 *
 * Zero-alpha inputs remain [Color.Transparent] so scripts that hide hover text
 * via `alpha == 0` stay hidden.
 */
fun resolveHoverTextColor(
    textColorArgb: Int,
    pillFill: Color,
    aeroHighlight: Color? = null,
    frostedEnvelope: List<Color> = emptyList(),
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color {
    val alphaByte = (textColorArgb ushr 24) and 0xFF
    if (alphaByte == 0) return Color.Transparent

    val raw = Color(textColorArgb)
    val backgrounds = resolveProjectedOverlayBackdropEnvelope(
        fillColor = pillFill,
        aeroHighlight = aeroHighlight,
        overrideEnvelope = frostedEnvelope,
    )

    val adjustedOpaque = ColorContrast.ensureMinContrastAgainstAll(
        fg = raw,
        backgrounds = backgrounds,
        minRatio = minRatio,
    )

    fun meetsContrastAt(alpha: Float): Boolean = backgrounds.all { bg ->
        val composited = compositeProjectedOverlayOverOpaque(adjustedOpaque, bg, alpha)
        ColorContrast.contrastRatio(composited, bg) >= minRatio
    }

    val rawAlpha = raw.alpha.coerceIn(0f, 1f)
    if (meetsContrastAt(rawAlpha)) {
        return adjustedOpaque.copy(alpha = rawAlpha)
    }
    if (!meetsContrastAt(1f)) {
        return adjustedOpaque.copy(alpha = 1f)
    }

    var lo = rawAlpha
    var hi = 1f
    repeat(16) {
        val mid = (lo + hi) * 0.5f
        if (meetsContrastAt(mid)) hi = mid else lo = mid
    }
    val quantizedAlpha = (ceil(hi * 255f) / 255f).coerceIn(rawAlpha, 1f)
    return adjustedOpaque.copy(alpha = quantizedAlpha)
}

/**
 * Pure vertical stacking calculation for [ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE].
 * Stacks above the avatar's nameplate and any active text [ProjectedWorldLabelKind.CHAT_BUBBLE]
 * so voice captions never overlap either element while remaining clamped inside viewport bounds.
 */
fun computeVoiceBubbleStackedTop(
    anchorScreenY: Float,
    nameplateTop: Float?,
    chatBubbleTop: Float?,
    bubbleHeightPx: Float,
    pointerHeightPx: Float,
    stackGapPx: Float,
    minTopPx: Float,
    maxTopPx: Float,
): Float {
    var desiredBottom = anchorScreenY
    if (nameplateTop != null) {
        desiredBottom = minOf(desiredBottom, nameplateTop - stackGapPx)
    }
    if (chatBubbleTop != null) {
        desiredBottom = minOf(desiredBottom, chatBubbleTop - stackGapPx)
    }
    return (desiredBottom - pointerHeightPx - bubbleHeightPx)
        .coerceIn(minTopPx, maxTopPx.coerceAtLeast(minTopPx))
}

/** WCAG-checked theme tokens for avatar nameplate voice speaking and muted indicators. */
data class ProjectedVoiceIndicatorColors(
    val okColor: Color,
    val warnColor: Color,
    val errorColor: Color,
    val mutedColor: Color,
) {
    /** Selects the active speaking indicator/border color for a discrete [band] (`1..4`). */
    fun colorForBand(band: Int): Color = when {
        band >= 4 -> errorColor
        band == 3 -> warnColor
        band >= 1 -> okColor
        else -> mutedColor
    }
}

/**
 * Resolves WCAG-checked voice indicator colors (`LocalLinkpoint.current.ok`,
 * `LocalLinkpoint.current.warn`, `MaterialTheme.colorScheme.error`, and muted neutral
 * `onSurfaceVariant`) against the nameplate pill fill and worst-case 3D scene bleed-through.
 */
fun resolveProjectedVoiceIndicatorColors(
    colorScheme: ColorScheme,
    extraColors: LinkpointColors,
    pillFill: Color,
    look: ResolvedLook,
    aeroHighlight: Color? = null,
    frostedEnvelope: List<Color> = emptyList(),
): ProjectedVoiceIndicatorColors {
    val backgrounds = resolveProjectedOverlayBackdropEnvelope(
        fillColor = pillFill,
        aeroHighlight = aeroHighlight,
        overrideEnvelope = frostedEnvelope,
    )
    return ProjectedVoiceIndicatorColors(
        okColor = resolveProjectedOverlayBorderColor(
            rawBorder = extraColors.ok,
            backgrounds = backgrounds,
            minRatio = look.chromeFloor,
        ),
        warnColor = resolveProjectedOverlayBorderColor(
            rawBorder = extraColors.warn,
            backgrounds = backgrounds,
            minRatio = look.chromeFloor,
        ),
        errorColor = resolveProjectedOverlayBorderColor(
            rawBorder = colorScheme.error,
            backgrounds = backgrounds,
            minRatio = look.chromeFloor,
        ),
        mutedColor = resolveProjectedOverlayBorderColor(
            rawBorder = colorScheme.onSurfaceVariant,
            backgrounds = backgrounds,
            minRatio = look.chromeFloor,
        ),
    )
}
