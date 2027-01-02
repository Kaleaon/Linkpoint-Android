package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Pure, JVM-testable desktop floater chrome resolver mirroring `floaterWindowChromeStyle()` in
 * `linkpoint-design/docs/shared/look.js:L577-L625` and `FloaterWindow.jsx:L90-L253`.
 *
 * Consumes all 7 [DesktopWindowChromeTokens] fields (`titleBarHeight`, `headerStyle`,
 * `cornerStyle`, `panelRadius`, `controlRadius`, `borderWidth`, `shadow`) and all 4
 * [DesktopSweepTokens] fields (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
 * Enforces WCAG 2.2 AA contrast (`>= 4.5:1` for titlebar, elbow badge, and action button text;
 * `>= 3.0:1` for active/inactive window borders) with zero Android framework dependencies.
 */
fun isPressEditorialLayout(layout: LayoutPack): Boolean = layout.look.head == HeadStyle.EDITORIAL && layout.look.card == CardStyle.QUIET

fun isSwissGridLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.SWISS_GRID || (layout.look.head == HeadStyle.STACK && layout.look.card == CardStyle.RULE)

fun isBrutalistLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.BRUTALIST

fun isCyberpunkLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.CYBERPUNK

fun isStargateCommandLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.STARGATE_COMMAND

fun isPipBoyLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.PIP_BOY

fun isOrbitalHudLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.ORBITAL_HUD

fun isWinampClassicLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.WINAMP_CLASSIC

fun isPspXmbLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.PSP_XMB

fun isCompactDockLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.COMPACT_DOCK

fun isArtDecoRuleLayout(layout: LayoutPack): Boolean = layout.look.head == HeadStyle.RULE && layout.look.card == CardStyle.RULE

fun resolveFloaterChromeInternal(
    layout: LayoutPack,
    colorScheme: ColorScheme,
    isActive: Boolean,
    isShaded: Boolean,
    desktopAdaptation: DesktopAdaptation = layout.desktopAdaptation,
    isLight: Boolean = ColorContrast.relativeLuminance(colorScheme.surface) >= 0.45,
    specularHighlight: Color = ColorContrast.specularHighlightFor(colorScheme),
    paletteOverlayColor: Color = Color.Unspecified,
    paletteOverlayOpacity: Float = 0f,
    paletteOverlayBlendMode: String? = null,
    highContrast: Boolean = false,
    lcars: LcarsChromeTokens = LookResolver.lcarsTokensFor(layout),
): ResolvedFloaterChrome {
    val textFloor = ColorContrast.textFloor(highContrast)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val wc = desktopAdaptation.windowChrome
    val sweep = desktopAdaptation.sweep
    val isEditorialPress = isPressEditorialLayout(layout)
    val isSwissGrid = isSwissGridLayout(layout)
    val isBrutalist = isBrutalistLayout(layout)
    val chromeProfile = resolveChromeProfile(layout)
    val isCyberpunk = isCyberpunkLayout(layout)
    val isStargateTacticalFrame = isStargateCommandLayout(layout)
    val isPipBoyBracketsFrame = isPipBoyLayout(layout)
    val isWinampClassicChrome = isWinampClassicLayout(layout)
    val isPspXmbChrome = isPspXmbLayout(layout)
    val isCompactDockChrome = isCompactDockLayout(layout)
    val isArtDecoRule = isArtDecoRuleLayout(layout) &&
        !isEditorialPress &&
        !isSwissGrid &&
        !isBrutalist &&
        !isCyberpunk &&
        !isStargateTacticalFrame
    val rawHeaderStyle = when {
        isEditorialPress -> DesktopHeaderStyle.EDITORIAL
        isSwissGrid -> DesktopHeaderStyle.RULE
        isBrutalist -> DesktopHeaderStyle.FLAT
        isCyberpunk -> DesktopHeaderStyle.STANDARD
        isStargateTacticalFrame -> DesktopHeaderStyle.STARGATE_TACTICAL
        else -> wc.headerStyle
    }
    val cornerStyle = when {
        isEditorialPress -> DesktopCornerStyle.QUIET
        isSwissGrid || isBrutalist || isCyberpunk || isArtDecoRule -> DesktopCornerStyle.SHARP
        else -> wc.cornerStyle
    }
    val effectivePanelRadius = if (isSwissGrid || isBrutalist || isArtDecoRule) 0.dp else wc.panelRadius
    val effectiveControlRadius = if (isSwissGrid || isBrutalist || isArtDecoRule) 0.dp else wc.controlRadius
    val effectiveTitleCapRadius = if (isSwissGrid || isBrutalist || isArtDecoRule) 0.dp else sweep.titleCapRadius
    val surfaceTreatment = LookResolver.effectiveSurfaceTreatment(layout, highContrast)
    val isGlossTreatment = surfaceTreatment == SurfaceTreatment.GLOSS
    val isFrostedTreatment = surfaceTreatment == SurfaceTreatment.FROSTED
    val isAquaPorcelainTreatment = surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
    val isLcarsSplitFrame = layout.navChrome == NavChrome.LCARS_SPLIT_FRAME
    val isSweepDesk = isLcarsSplitFrame &&
        !isEditorialPress &&
        !isSwissGrid &&
        !isBrutalist &&
        layout.look.head == HeadStyle.SWEEP &&
        layout.look.card != CardStyle.CHAMFER
    val isTitlebarChrome = layout.look.head == HeadStyle.TITLEBAR
    val shadowPolicy = layout.shadowPolicy
    val isFlatOverlay = LookResolver.isFlatOverlayChrome(layout, highContrast = highContrast)
    val isBevelFrame = shadowPolicy == ShadowPolicy.BEVEL
    val isSharpFlatOverlay = isFlatOverlay &&
        layout.cornerProfile == CornerProfile.SHARP &&
        layout.cornerMedium <= 0.dp &&
        cornerStyle == DesktopCornerStyle.SHARP
    val isChamferFrame = layout.look.card == CardStyle.CHAMFER
    val isMacAquaChrome = !isEditorialPress &&
        !isSwissGrid &&
        !isBrutalist &&
        !isBevelFrame &&
        !isSweepDesk &&
        !isTitlebarChrome &&
        !isStargateTacticalFrame &&
        (layout.navChrome == NavChrome.MAC_AQUA || isAquaPorcelainTreatment)
    val isTonalCard = layout.look.card == CardStyle.TONAL
    val isBorderlessTonal = isTonalCard && !highContrast && wc.borderWidth <= 0.dp
    val windowSurface = when {
        isMacAquaChrome -> colorScheme.surfaceContainerLowest
        isTonalCard -> colorScheme.surfaceContainerHigh
        else -> colorScheme.surface
    }
    val isCyberpunkCornerTicksFrame = isCyberpunk
    val isGeometricStepped = !isEditorialPress &&
        !isSwissGrid &&
        !isBrutalist &&
        !isCyberpunkCornerTicksFrame &&
        !isPipBoyBracketsFrame &&
        (isArtDecoRule || rawHeaderStyle == DesktopHeaderStyle.GEOMETRIC_STEPPED) &&
        !isBevelFrame &&
        !isTitlebarChrome &&
        !isSweepDesk &&
        !isStargateTacticalFrame &&
        !isMacAquaChrome
    val headerStyle = if (isGeometricStepped) DesktopHeaderStyle.GEOMETRIC_STEPPED else rawHeaderStyle
    val isGlassChrome = !isEditorialPress &&
        !isSwissGrid &&
        !isBrutalist &&
        !isCyberpunkCornerTicksFrame &&
        !isPipBoyBracketsFrame &&
        !isBevelFrame &&
        !isSweepDesk &&
        !isTitlebarChrome &&
        !isGeometricStepped &&
        !isStargateTacticalFrame &&
        !isMacAquaChrome &&
        (headerStyle == DesktopHeaderStyle.GLASS || isGlossTreatment || isFrostedTreatment)
    val isOrbitalHudChrome = isOrbitalHudLayout(layout) &&
        !isEditorialPress &&
        !isSwissGrid &&
        !isBrutalist &&
        !isCyberpunkCornerTicksFrame &&
        !isPipBoyBracketsFrame &&
        !isBevelFrame &&
        !isSweepDesk &&
        !isTitlebarChrome &&
        !isGeometricStepped &&
        !isStargateTacticalFrame &&
        !isMacAquaChrome

    var roundedTopCornerRadius: Dp = 0.dp
    var roundedBottomCornerRadius: Dp = 0.dp
    val shape: Shape = when {
        (isBevelFrame && !isWinampClassicChrome) || isSharpFlatOverlay || isSwissGrid || isBrutalist || isGeometricStepped -> RectangleShape

        isMacAquaChrome -> {
            val radius = if (isShaded) layout.cornerSmall else layout.cornerMedium
            val resolvedRadius = radius.coerceAtLeast(0.dp)
            roundedTopCornerRadius = resolvedRadius
            roundedBottomCornerRadius = resolvedRadius
            if (radius <= 0.dp) RectangleShape else RoundedCornerShape(radius)
        }

        isChamferFrame -> resolveChamferShape(
            layout = layout,
            cyberpunkCutSize = if (isShaded) {
                layout.cornerSmall.coerceAtLeast(4.dp)
            } else {
                layout.cornerMedium.coerceAtLeast(CYBERPUNK_CHAMFER_CUT_SIZE)
            },
            symmetricCutSize = if (isShaded) {
                layout.cornerSmall.coerceAtLeast(4.dp)
            } else {
                layout.cornerMedium.coerceAtLeast(6.dp)
            },
        )

        (isGlossTreatment || LookResolver.usesFrostedCapsuleFloaterCorners(layout)) && isGlassChrome -> {
            val radius = if (isShaded) layout.cornerSmall else layout.cornerLarge
            val resolvedRadius = radius.coerceAtLeast(0.dp)
            roundedTopCornerRadius = resolvedRadius
            roundedBottomCornerRadius = resolvedRadius
            if (radius <= 0.dp) RectangleShape else RoundedCornerShape(radius)
        }

        isSweepDesk -> {
            val topRadius = wc.panelRadius.coerceAtLeast(0.dp)
            val bottomRadius = (topRadius - lcars.sweepDeskBottomCornerDelta).coerceAtLeast(0.dp)
            roundedTopCornerRadius = topRadius
            roundedBottomCornerRadius = when {
                topRadius <= 0.dp -> 0.dp
                isShaded -> topRadius
                else -> bottomRadius
            }
            if (topRadius <= 0.dp) {
                RectangleShape
            } else if (isShaded) {
                RoundedCornerShape(topRadius)
            } else {
                RoundedCornerShape(
                    topStart = topRadius,
                    topEnd = topRadius,
                    bottomEnd = bottomRadius,
                    bottomStart = bottomRadius,
                )
            }
        }

        cornerStyle == DesktopCornerStyle.PILL -> {
            val topRadius = wc.panelRadius.coerceAtLeast(16.dp)
            val bottomRadius = (topRadius - 8.dp).coerceAtLeast(8.dp)
            roundedTopCornerRadius = topRadius
            roundedBottomCornerRadius = if (isShaded) topRadius else bottomRadius
            if (isShaded) {
                RoundedCornerShape(topRadius)
            } else {
                RoundedCornerShape(
                    topStart = topRadius,
                    topEnd = topRadius,
                    bottomEnd = bottomRadius,
                    bottomStart = bottomRadius,
                )
            }
        }

        isCompactDockChrome -> {
            val resolvedRadius = effectivePanelRadius.coerceAtLeast(0.dp)
            roundedTopCornerRadius = resolvedRadius
            roundedBottomCornerRadius = resolvedRadius
            if (resolvedRadius <= 0.dp) RectangleShape else RoundedCornerShape(resolvedRadius)
        }

        cornerStyle == DesktopCornerStyle.SHARP -> {
            val resolvedRadius = wc.panelRadius.coerceAtLeast(0.dp)
            roundedTopCornerRadius = resolvedRadius
            roundedBottomCornerRadius = resolvedRadius
            if (wc.panelRadius <= 0.dp) RectangleShape else RoundedCornerShape(wc.panelRadius)
        }

        cornerStyle == DesktopCornerStyle.QUIET -> {
            val quietRadius = (if (isShaded) (wc.panelRadius * 0.75f) else wc.panelRadius).coerceAtMost(6.dp)
            val resolvedRadius = quietRadius.coerceAtLeast(0.dp)
            roundedTopCornerRadius = resolvedRadius
            roundedBottomCornerRadius = resolvedRadius
            if (quietRadius <= 0.dp) RectangleShape else RoundedCornerShape(quietRadius)
        }

        else -> {
            val radius = if (isShaded) (wc.panelRadius * 0.8f) else wc.panelRadius
            val resolvedRadius = radius.coerceAtLeast(0.dp)
            roundedTopCornerRadius = resolvedRadius
            roundedBottomCornerRadius = resolvedRadius
            if (radius <= 0.dp) RectangleShape else RoundedCornerShape(radius)
        }
    }
    val titleBarFocusShape: Shape = resolveFloaterTitleBarFocusShape(
        panelShape = shape,
        isShaded = isShaded,
        roundedTopCornerRadius = roundedTopCornerRadius,
        chamferCutSize = when {
            (isBevelFrame && !isWinampClassicChrome) || isSharpFlatOverlay || isSwissGrid || isBrutalist || isGeometricStepped -> 0.dp

            isChamferFrame -> if (isShaded) {
                layout.cornerSmall.coerceAtLeast(4.dp)
            } else if (layout.key == LayoutPacks.CYBERPUNK.key) {
                layout.cornerMedium.coerceAtLeast(CYBERPUNK_CHAMFER_CUT_SIZE)
            } else {
                layout.cornerMedium.coerceAtLeast(6.dp)
            }

            else -> 0.dp
        },
        asymmetricTopEndOnlyChamfer = layout.key == LayoutPacks.CYBERPUNK.key,
    )

    val borderWidth: Dp = when {
        isBevelFrame && !isWinampClassicChrome -> wc.borderWidth.coerceAtLeast(2.dp)
        highContrast -> wc.borderWidth.coerceAtLeast(2.dp)
        isSweepDesk -> wc.borderWidth.coerceAtLeast(0.dp)
        isChamferFrame -> wc.borderWidth.coerceAtLeast(1.25.dp)
        isBorderlessTonal -> 0.dp
        else -> wc.borderWidth.coerceAtLeast(1.dp)
    }
    val orbitalAccentColor: Color = if (isOrbitalHudChrome) {
        resolveOrbitalCapsuleBorderColor(
            colorScheme = colorScheme,
            highContrast = highContrast,
        )
    } else {
        Color.Unspecified
    }
    val orbitalWindowFrostedEnvelope: List<Color> = if (isOrbitalHudChrome) {
        resolveOrbitalWindowFrostedEnvelope(
            windowSurface = windowSurface,
            specularHighlight = specularHighlight,
            isLight = isLight,
            paletteOverlayColor = paletteOverlayColor,
            paletteOverlayOpacity = paletteOverlayOpacity,
            paletteOverlayBlendMode = paletteOverlayBlendMode,
            textFloor = textFloor,
        )
    } else {
        emptyList()
    }
    val border: BorderStroke? = resolveFloaterWindowBorder(
        isBevelFrame = isBevelFrame && !isWinampClassicChrome,
        borderWidth = borderWidth,
        isOrbitalHudChrome = isOrbitalHudChrome,
        isActive = isActive,
        chromeProfile = chromeProfile,
        orbitalAccentColor = orbitalAccentColor,
        orbitalWindowFrostedEnvelope = orbitalWindowFrostedEnvelope,
        colorScheme = colorScheme,
        windowSurface = windowSurface,
        chromeFloor = chromeFloor,
    )

    val shadow: DesktopShadowSpec = when {
        isBevelFrame -> {
            if (!wc.shadow.enabled) {
                DesktopShadowSpec.NONE
            } else {
                val offsetX = if (isActive) wc.shadow.offsetX.coerceIn(3.dp, 4.dp) else wc.shadow.offsetX.coerceAtMost(2.dp).coerceAtLeast(1.dp)
                val offsetY = if (isActive) wc.shadow.offsetY.coerceIn(3.dp, 4.dp) else wc.shadow.offsetY.coerceAtMost(2.dp).coerceAtLeast(1.dp)
                wc.shadow.copy(
                    enabled = true,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    blurRadius = 0.dp,
                )
            }
        }

        isFlatOverlay || isBrutalist || shadowPolicy == ShadowPolicy.NONE -> DesktopShadowSpec.NONE

        !wc.shadow.enabled -> DesktopShadowSpec.NONE

        isActive -> wc.shadow

        else -> wc.shadow.copy(
            offsetX = wc.shadow.offsetX * 0.5f,
            offsetY = wc.shadow.offsetY * 0.5f,
            blurRadius = wc.shadow.blurRadius * 0.5f,
            color = wc.shadow.color.copy(alpha = (wc.shadow.color.alpha * 0.65f).coerceIn(0f, 1f)),
        )
    }
    val elevation: Dp = if (isBevelFrame || isFlatOverlay || isBrutalist || shadowPolicy == ShadowPolicy.NONE) {
        0.dp
    } else {
        LookResolver.resolveDesktopShadowElevation(
            shadow = shadow,
            maxElevation = if (isActive) 16.dp else 8.dp,
        )
    }

    val titleBarBackground: Color = when {
        isMacAquaChrome -> if (isActive) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainer

        isGlassChrome && highContrast -> if (isActive) colorScheme.primary else colorScheme.surfaceContainerHigh

        isGlassChrome && isActive -> ColorContrast.compositeOver(
            foreground = colorScheme.primaryContainer.copy(alpha = 0.38f),
            background = windowSurface,
        ).copy(alpha = 0.82f)

        isGlassChrome -> ColorContrast.compositeOver(
            foreground = colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
            background = windowSurface,
        ).copy(alpha = 0.78f)

        isTitlebarChrome -> if (isActive) colorScheme.primary else colorScheme.secondary

        else -> when (headerStyle) {
            DesktopHeaderStyle.RULE,
            DesktopHeaderStyle.GEOMETRIC_STEPPED,
            -> if (isActive) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainer

            DesktopHeaderStyle.EDITORIAL -> if (isActive) colorScheme.surfaceContainer else windowSurface

            DesktopHeaderStyle.GLASS -> if (highContrast) {
                if (isActive) colorScheme.primary else colorScheme.surfaceContainerHigh
            } else {
                val tint = if (isActive) {
                    colorScheme.primaryContainer.copy(alpha = 0.72f)
                } else {
                    colorScheme.surfaceContainerHigh.copy(alpha = 0.78f)
                }
                ColorContrast.compositeOver(foreground = tint, background = windowSurface)
            }

            DesktopHeaderStyle.FLAT -> if (isActive) colorScheme.primary else windowSurface

            DesktopHeaderStyle.STARGATE_TACTICAL -> if (isActive) {
                colorScheme.surfaceContainerHigh
            } else {
                colorScheme.surfaceContainer
            }

            DesktopHeaderStyle.LCARS_ELBOW -> when {
                isActive -> colorScheme.primary

                highContrast -> when (sweep.accentBand) {
                    DesktopAccentBand.PRIMARY -> colorScheme.secondary
                    DesktopAccentBand.SECONDARY -> colorScheme.tertiary
                }

                isTitlebarChrome -> colorScheme.secondary

                isTonalCard -> colorScheme.surfaceContainerHighest

                else -> colorScheme.surfaceContainerHigh
            }

            DesktopHeaderStyle.STANDARD,
            DesktopHeaderStyle.TERMINAL_BAR,
            -> when {
                isActive -> colorScheme.primary
                isTitlebarChrome -> colorScheme.secondary
                isTonalCard -> colorScheme.surfaceContainerHighest
                else -> colorScheme.surfaceContainerHigh
            }
        }
    }
    val opaqueTitleBarBackground = ColorContrast.compositeOver(titleBarBackground, windowSurface)
    val titleBarForeground: Color = if (isMacAquaChrome) {
        val preferred = if (isActive) colorScheme.onSurface else colorScheme.onSurfaceVariant
        ColorContrast.bestOnMacAquaPinstripeColor(
            base = colorScheme.surfaceContainerHigh,
            stripeColor = colorScheme.onSurface,
            preferred = preferred,
            alternate = colorScheme.onSurface,
            additionalBackgrounds = listOf(opaqueTitleBarBackground),
            minRatio = textFloor,
        )
    } else if (isGlassChrome && !highContrast) {
        val opaqueTint = titleBarBackground.copy(alpha = 1f)
        val glossHighlight = ColorContrast.specularHighlightFor(colorScheme)
        val preferred = if (isActive) colorScheme.onPrimaryContainer else colorScheme.onSurface
        val candidate = ColorContrast.bestOnGlossedColor(
            base = opaqueTitleBarBackground,
            highlight = glossHighlight,
            preferred = preferred,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
        val glossedComposited = ColorContrast.aeroGlossCompositedSurface(opaqueTitleBarBackground, glossHighlight)
        if (isFrostedTreatment) {
            val frostedAlpha = titleBarBackground.alpha.coerceIn(0.72f, 0.90f)
            val frostedEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = opaqueTint,
                alpha = frostedAlpha,
                highlight = specularHighlight,
                isLight = isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
                minTextContrast = textFloor,
            )
            ColorContrast.ensureMinContrastAgainstAll(
                fg = candidate,
                backgrounds = buildFrostedTitleBarEnvelope(opaqueTitleBarBackground, glossedComposited, frostedEnvelope, isPspXmbChrome),
                minRatio = textFloor,
            )
        } else if (ColorContrast.contrastRatio(candidate, opaqueTint) >= textFloor &&
            ColorContrast.contrastRatio(candidate, glossedComposited) >= textFloor
        ) {
            candidate
        } else {
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = candidate,
                bg1 = glossedComposited,
                bg2 = opaqueTint,
                minRatio = textFloor,
            )
        }
    } else {
        val preferredTitleFg = when {
            headerStyle == DesktopHeaderStyle.RULE ||
                headerStyle == DesktopHeaderStyle.GEOMETRIC_STEPPED ||
                headerStyle == DesktopHeaderStyle.EDITORIAL -> colorScheme.onSurface

            headerStyle == DesktopHeaderStyle.STARGATE_TACTICAL -> if (isActive) colorScheme.onSurface else colorScheme.onSurfaceVariant

            headerStyle == DesktopHeaderStyle.GLASS && isActive && !highContrast -> colorScheme.onPrimaryContainer

            headerStyle == DesktopHeaderStyle.FLAT && !isActive -> colorScheme.onSurfaceVariant

            isActive -> colorScheme.onPrimary

            isTitlebarChrome -> colorScheme.onSecondary

            headerStyle == DesktopHeaderStyle.LCARS_ELBOW && highContrast -> when (sweep.accentBand) {
                DesktopAccentBand.PRIMARY -> colorScheme.onSecondary
                DesktopAccentBand.SECONDARY -> colorScheme.onTertiary
            }

            else -> colorScheme.onSurfaceVariant
        }
        val baseTitleFg = ColorContrast.bestOnColor(
            container = opaqueTitleBarBackground,
            preferred = preferredTitleFg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
        if (isWinampClassicChrome && !highContrast) {
            val topGradientBg = ColorContrast.compositeOver(
                foreground = ColorContrast.WHITE.copy(alpha = 0.10f),
                background = opaqueTitleBarBackground,
            )
            val bottomGradientBg = ColorContrast.compositeOver(
                foreground = ColorContrast.BLACK.copy(alpha = 0.28f),
                background = opaqueTitleBarBackground,
            )
            val midGradientBg = ColorContrast.blend(topGradientBg, bottomGradientBg, 0.5f)
            ColorContrast.ensureMinContrastAgainstAll(
                fg = baseTitleFg,
                backgrounds = listOf(opaqueTitleBarBackground, midGradientBg),
                minRatio = textFloor,
            )
        } else {
            baseTitleFg
        }
    }
    val headerAccentRuleColor: Color = ColorContrast.ensureMinContrast(
        fg = if (isActive) colorScheme.primary else colorScheme.outlineVariant,
        bg = opaqueTitleBarBackground,
        minRatio = chromeFloor,
    )
    val headerSecondaryRuleColor: Color = ColorContrast.ensureMinContrast(
        fg = colorScheme.outlineVariant,
        bg = opaqueTitleBarBackground,
        minRatio = chromeFloor,
    )
    val stargateChevronLockColor: Color = if (headerStyle == DesktopHeaderStyle.STARGATE_TACTICAL) {
        ColorContrast.ensureMinContrast(
            fg = if (isActive) colorScheme.primary else colorScheme.outlineVariant,
            bg = opaqueTitleBarBackground,
            minRatio = chromeFloor,
        )
    } else {
        Color.Unspecified
    }
    val stargateTacticalDividerColor: Color = if (headerStyle == DesktopHeaderStyle.STARGATE_TACTICAL) {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = if (isActive) colorScheme.primary else colorScheme.outlineVariant,
            backgrounds = listOf(windowSurface.copy(alpha = 1f), opaqueTitleBarBackground),
            minRatio = chromeFloor,
        )
    } else {
        Color.Unspecified
    }
    val orbitalBeaconColor: Color = if (isOrbitalHudChrome) {
        val opaqueTitleTint = titleBarBackground.copy(alpha = 1f)
        val beaconBackgrounds = buildList {
            add(opaqueTitleBarBackground)
            add(opaqueTitleTint)
            if (isFrostedTreatment) {
                val frostedTitleAlpha = titleBarBackground.alpha.coerceIn(0.72f, 0.90f)
                addAll(
                    ColorContrast.frostedControlCompositeEnvelope(
                        baseSurface = opaqueTitleTint,
                        alpha = frostedTitleAlpha,
                        highlight = specularHighlight,
                        isLight = isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                        overlayColor = paletteOverlayColor,
                        overlayOpacity = paletteOverlayOpacity,
                        overlayBlendMode = paletteOverlayBlendMode,
                        minTextContrast = textFloor,
                    ),
                )
                if (titleBarBackground.alpha < 0.999f) {
                    orbitalWindowFrostedEnvelope.forEach { bg ->
                        add(ColorContrast.compositeOver(titleBarBackground, bg))
                    }
                }
            }
        }
        ColorContrast.ensureMinContrastAgainstAll(
            fg = orbitalAccentColor,
            backgrounds = beaconBackgrounds,
            minRatio = chromeFloor,
        )
    } else {
        Color.Unspecified
    }
    val useMonospaceTitle = headerStyle == DesktopHeaderStyle.TERMINAL_BAR
    val titleCasing = resolveHeadStyleTitleCasing(layout)
    val titleFontWeight = if (layout.look.head == HeadStyle.PIVOT && layout.look.card == CardStyle.FLAT) {
        FontWeight.Light
    } else {
        FontWeight.SemiBold
    }

    val titleBarGap = resolveFloaterTitleBarGap(
        isCompactGap = isTitlebarChrome || isCompactDockChrome,
        headerStyle = headerStyle,
    )
    val titleBarPadding = when {
        isSweepDesk -> PaddingValues(
            start = 0.dp,
            top = 0.dp,
            end = lcars.sweepDeskTitleBarEndPadding,
            bottom = 0.dp,
        )

        isTitlebarChrome -> PaddingValues(start = 8.dp, top = 0.dp, end = 3.dp, bottom = 0.dp)

        isCompactDockChrome -> PaddingValues(start = 6.dp, top = 0.dp, end = 4.dp, bottom = 0.dp)

        headerStyle == DesktopHeaderStyle.EDITORIAL -> PaddingValues(start = 10.dp, top = 0.dp, end = 6.dp, bottom = 0.dp)

        else -> resolveRadiusAwareTitleBarPadding(roundedTopCornerRadius)
    }
    val titleLetterSpacingEm = resolveFloaterTitleLetterSpacingEm(
        layout = layout,
        desktopAdaptation = desktopAdaptation,
        headerStyle = headerStyle,
        isCompactTracking = isTitlebarChrome || isCompactDockChrome,
        isGeometricStepped = isGeometricStepped,
    )

    val showElbowBar = isSweepDesk && sweep.showElbowBar
    val elbowBadge = resolveFloaterElbowBadgeTokens(
        isActive = isActive,
        isSweepDesk = isSweepDesk,
        sweep = sweep,
        colorScheme = colorScheme,
        opaqueTitleBarBackground = opaqueTitleBarBackground,
        windowSurface = windowSurface,
        effectiveTitleCapRadius = effectiveTitleCapRadius,
        roundedTopCornerRadius = roundedTopCornerRadius,
        lcars = lcars,
        chromeFloor = chromeFloor,
        textFloor = textFloor,
    )

    val actionButtonChrome = resolveFloaterActionButtonChrome(
        layout = layout,
        colorScheme = colorScheme,
        isTitlebarChrome = isTitlebarChrome,
        isBevelFrame = isBevelFrame,
        isSweepDesk = isSweepDesk,
        isPspXmbChrome = isPspXmbChrome,
        isMacAquaChrome = isMacAquaChrome,
        isSharpFlatOverlay = isSharpFlatOverlay,
        isGeometricStepped = isGeometricStepped,
        isSwissGrid = isSwissGrid,
        isBrutalist = isBrutalist,
        chromeProfile = chromeProfile,
        isChamferFrame = isChamferFrame,
        isWinampClassicChrome = isWinampClassicChrome,
        isBorderlessTonal = isBorderlessTonal,
        highContrast = highContrast,
        effectiveControlRadius = effectiveControlRadius,
        windowSurface = windowSurface,
        titleBarBackground = titleBarBackground,
        opaqueTitleBarBackground = opaqueTitleBarBackground,
        titleBarForeground = titleBarForeground,
        textFloor = textFloor,
    )

    return ResolvedFloaterChrome(
        isActive = isActive,
        isShaded = isShaded,
        isSweepDesk = isSweepDesk,
        isTitlebarChrome = isTitlebarChrome,
        isBevelFrame = isBevelFrame,
        isGlassChrome = isGlassChrome,
        isOrbitalHudChrome = isOrbitalHudChrome,
        isStargateTacticalFrame = isStargateTacticalFrame,
        isMacAquaChrome = isMacAquaChrome,
        isCyberpunkCornerTicksFrame = isCyberpunkCornerTicksFrame,
        isPipBoyBracketsFrame = isPipBoyBracketsFrame,
        isWinampClassicChrome = isWinampClassicChrome,
        isPspXmbChrome = isPspXmbChrome,
        isCompactDockChrome = isCompactDockChrome,
        shadowPolicy = shadowPolicy,
        headerStyle = headerStyle,
        cornerStyle = cornerStyle,
        panelRadius = effectivePanelRadius,
        bottomCornerRadius = roundedBottomCornerRadius,
        controlRadius = effectiveControlRadius,
        shape = shape,
        titleBarFocusShape = titleBarFocusShape,
        border = border,
        borderWidth = borderWidth,
        elevation = elevation,
        shadow = shadow,
        windowSurface = windowSurface,
        titleBarHeight = wc.titleBarHeight,
        titleBarBackground = titleBarBackground,
        titleBarForeground = titleBarForeground,
        titleBarGap = titleBarGap,
        titleBarPadding = titleBarPadding,
        titleLetterSpacingEm = titleLetterSpacingEm,
        headerAccentRuleColor = headerAccentRuleColor,
        headerSecondaryRuleColor = headerSecondaryRuleColor,
        stargateChevronLockColor = stargateChevronLockColor,
        stargateTacticalDividerColor = stargateTacticalDividerColor,
        orbitalBeaconColor = orbitalBeaconColor,
        useMonospaceTitle = useMonospaceTitle,
        titleCasing = titleCasing,
        titleFontWeight = titleFontWeight,
        showElbowBar = showElbowBar,
        elbowWidth = sweep.elbowWidth,
        titleCapRadius = effectiveTitleCapRadius,
        accentBand = sweep.accentBand,
        elbowBadge = elbowBadge,
        actionButtonStyle = actionButtonChrome.style,
        actionButtonSize = actionButtonChrome.size,
        actionButtonShape = actionButtonChrome.shape,
        actionButtonBackground = actionButtonChrome.background,
        actionButtonForeground = actionButtonChrome.foreground,
        actionButtonBorderWidth = actionButtonChrome.borderWidth,
        actionButtonUseBevel = actionButtonChrome.useBevel,
        actionButtonAlpha = actionButtonChrome.alpha,
    )
}

private fun resolveOrbitalWindowFrostedEnvelope(
    windowSurface: Color,
    specularHighlight: Color,
    isLight: Boolean,
    paletteOverlayColor: Color,
    paletteOverlayOpacity: Float,
    paletteOverlayBlendMode: String?,
    textFloor: Double,
): List<Color> {
    val cardEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = windowSurface,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = specularHighlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = paletteOverlayColor,
        overlayOpacity = paletteOverlayOpacity,
        overlayBlendMode = paletteOverlayBlendMode,
        minTextContrast = textFloor,
    )
    val panelEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = windowSurface,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = specularHighlight,
        isLight = isLight,
        refractionStrength = 0.95f,
        overlayColor = paletteOverlayColor,
        overlayOpacity = paletteOverlayOpacity,
        overlayBlendMode = paletteOverlayBlendMode,
        minTextContrast = textFloor,
    )
    return buildList(cardEnvelope.size + panelEnvelope.size + 1) {
        add(windowSurface.copy(alpha = 1f))
        addAll(cardEnvelope)
        addAll(panelEnvelope)
    }
}

private fun resolveFloaterTitleBarGap(
    isCompactGap: Boolean,
    headerStyle: DesktopHeaderStyle,
): Dp = when {
    isCompactGap -> 4.dp
    headerStyle == DesktopHeaderStyle.FLAT -> 6.dp
    else -> 7.dp
}

private fun resolveFloaterTitleLetterSpacingEm(
    layout: LayoutPack,
    desktopAdaptation: DesktopAdaptation,
    headerStyle: DesktopHeaderStyle,
    isCompactTracking: Boolean,
    isGeometricStepped: Boolean,
): Float = when {
    headerStyle == DesktopHeaderStyle.EDITORIAL -> 0.0f

    isCompactTracking -> 0.04f

    isGeometricStepped -> desktopAdaptation.menuBar.letterSpacingEm.takeIf { it > 0f }
        ?: (layout.headerLetterSpacing / 10f).coerceAtMost(0.14f)

    layout.headerLetterSpacing <= 0f -> 0.0f

    else -> (layout.headerLetterSpacing / 10f).coerceAtMost(0.14f)
}

private data class FloaterActionButtonChrome(
    val style: FloaterActionButtonStyle,
    val size: Dp,
    val shape: Shape,
    val background: Color,
    val foreground: Color,
    val borderWidth: Dp,
    val useBevel: Boolean,
    val alpha: Float,
)

private fun resolveFloaterActionButtonChrome(
    layout: LayoutPack,
    colorScheme: ColorScheme,
    isTitlebarChrome: Boolean,
    isBevelFrame: Boolean,
    isSweepDesk: Boolean,
    isPspXmbChrome: Boolean,
    isMacAquaChrome: Boolean,
    isSharpFlatOverlay: Boolean,
    isGeometricStepped: Boolean,
    isSwissGrid: Boolean,
    isBrutalist: Boolean,
    chromeProfile: ChromeProfile,
    isChamferFrame: Boolean,
    isWinampClassicChrome: Boolean,
    isBorderlessTonal: Boolean,
    highContrast: Boolean,
    effectiveControlRadius: Dp,
    windowSurface: Color,
    titleBarBackground: Color,
    opaqueTitleBarBackground: Color,
    titleBarForeground: Color,
    textFloor: Double,
): FloaterActionButtonChrome {
    val isBevelActionButton = isTitlebarChrome || (isBevelFrame && !isWinampClassicChrome)
    val style = when {
        isBevelActionButton -> FloaterActionButtonStyle.BEVEL
        isSweepDesk || isPspXmbChrome -> FloaterActionButtonStyle.PILL
        isMacAquaChrome -> FloaterActionButtonStyle.TRAFFIC_LIGHT
        else -> FloaterActionButtonStyle.OUTLINED
    }
    val size = if (isBevelActionButton) 28.dp else 24.dp
    val shape = when {
        isBevelActionButton || isSharpFlatOverlay || isGeometricStepped || isSwissGrid || isBrutalist -> RectangleShape

        isChamferFrame -> {
            val cutSize = layout.cornerSmall.coerceAtLeast(4.dp)
            resolveChamferShape(layout = layout, cyberpunkCutSize = cutSize, symmetricCutSize = cutSize)
        }

        isPspXmbChrome -> RoundedCornerShape(999.dp)

        effectiveControlRadius <= 0.dp -> RectangleShape

        else -> RoundedCornerShape(effectiveControlRadius)
    }
    val background = if (isBevelActionButton) windowSurface else Color.Transparent
    val foreground = if (isBevelActionButton) {
        ColorContrast.bestOnColor(
            container = windowSurface,
            preferred = colorScheme.onSurface,
            alternate = colorScheme.onBackground,
            minRatio = textFloor,
        )
    } else {
        titleBarForeground
    }
    val borderWidth = if (isBevelActionButton || isBorderlessTonal) {
        0.dp
    } else {
        resolveHighContrastHairlineWidth(highContrast = highContrast, baseWidth = 1.dp)
    }
    val alpha = if (isBevelActionButton || chromeProfile.usesWireframeChromePolicy) {
        1f
    } else {
        val targetBackgrounds = buildList {
            add(if (highContrast) opaqueTitleBarBackground else titleBarBackground)
            if (isPspXmbChrome && !highContrast) {
                add(opaqueTitleBarBackground)
                addAll(pspXmbSheenPeakSurfaces(opaqueTitleBarBackground))
            }
        }
        resolveActionButtonAlpha(
            foreground = foreground,
            backgrounds = targetBackgrounds,
            preferredAlpha = if (isWinampClassicChrome) 0.92f else 0.85f,
            minRatio = textFloor,
        )
    }
    return FloaterActionButtonChrome(
        style = style,
        size = size,
        shape = shape,
        background = background,
        foreground = foreground,
        borderWidth = borderWidth,
        useBevel = isBevelActionButton,
        alpha = alpha,
    )
}

private fun resolveFloaterWindowBorder(
    isBevelFrame: Boolean,
    borderWidth: Dp,
    isOrbitalHudChrome: Boolean,
    isActive: Boolean,
    chromeProfile: ChromeProfile,
    orbitalAccentColor: Color,
    orbitalWindowFrostedEnvelope: List<Color>,
    colorScheme: ColorScheme,
    windowSurface: Color,
    chromeFloor: Double,
): BorderStroke? = when {
    isBevelFrame || borderWidth <= 0.dp -> null

    isOrbitalHudChrome -> {
        val activeBorderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = orbitalAccentColor,
            backgrounds = orbitalWindowFrostedEnvelope,
            minRatio = chromeFloor,
        )
        val resolvedBorderColor = if (isActive) {
            activeBorderColor
        } else {
            resolveDistinctOrbitalInactiveBorderColor(
                activeBorderColor = activeBorderColor,
                orbitalAccentColor = orbitalAccentColor,
                colorScheme = colorScheme,
                backgrounds = orbitalWindowFrostedEnvelope,
                chromeFloor = chromeFloor,
            )
        }
        BorderStroke(borderWidth, resolvedBorderColor)
    }

    else -> {
        val rawBorderColor = if (isActive || chromeProfile == ChromeProfile.TERMINAL_CRT) {
            colorScheme.primary
        } else {
            colorScheme.outlineVariant
        }
        val safeBorderColor = ColorContrast.ensureMinContrast(
            fg = rawBorderColor,
            bg = windowSurface,
            minRatio = chromeFloor,
        )
        BorderStroke(borderWidth, safeBorderColor)
    }
}

const val HIGH_CONTRAST_CHROME_FLOOR = ColorContrast.WCAG_HIGH_CONTRAST_CHROME
private const val ORBITAL_INACTIVE_BORDER_BLEND_RATIO = 0.55f

/**
 * Resolves the inactive Orbital HUD floater border by blending [orbitalAccentColor] toward
 * [ColorScheme.outlineVariant] and clamping against [backgrounds] to [chromeFloor], while
 * guaranteeing the resulting solid color never equals [activeBorderColor].
 */
private fun resolveDistinctOrbitalInactiveBorderColor(
    activeBorderColor: Color,
    orbitalAccentColor: Color,
    colorScheme: ColorScheme,
    backgrounds: List<Color>,
    chromeFloor: Double,
): Color {
    val outline = colorScheme.outlineVariant.copy(alpha = 1f)
    val blendedSeed = ColorContrast.blend(
        orbitalAccentColor.copy(alpha = 1f),
        outline,
        ORBITAL_INACTIVE_BORDER_BLEND_RATIO,
    )
    val primaryCandidate = ColorContrast.ensureMinContrastAgainstAll(
        fg = blendedSeed,
        backgrounds = backgrounds,
        minRatio = chromeFloor,
    )
    if (primaryCandidate != activeBorderColor) {
        return primaryCandidate
    }
    val fallbackSeeds = listOf(
        outline,
        colorScheme.onSurfaceVariant.copy(alpha = 1f),
        colorScheme.secondary.copy(alpha = 1f),
        colorScheme.tertiary.copy(alpha = 1f),
    )
    for (seed in fallbackSeeds) {
        val candidate = ColorContrast.ensureMinContrastAgainstAll(
            fg = seed,
            backgrounds = backgrounds,
            minRatio = chromeFloor,
        )
        if (candidate != activeBorderColor) {
            return candidate
        }
    }
    val shiftTargets = listOf(outline, ColorContrast.BLACK, ColorContrast.WHITE)
    for (target in shiftTargets) {
        for (step in 1..32) {
            val candidate = ColorContrast.blend(activeBorderColor, target, step / 32f)
            if (candidate != activeBorderColor &&
                backgrounds.all { bg -> ColorContrast.contrastRatio(candidate, bg) >= chromeFloor }
            ) {
                return candidate
            }
        }
    }
    return primaryCandidate
}

private fun resolveFloaterElbowBadgeTokens(
    isActive: Boolean,
    isSweepDesk: Boolean,
    sweep: DesktopSweepTokens,
    colorScheme: ColorScheme,
    opaqueTitleBarBackground: Color,
    windowSurface: Color,
    effectiveTitleCapRadius: Dp,
    roundedTopCornerRadius: Dp,
    lcars: LcarsChromeTokens,
    chromeFloor: Double,
    textFloor: Double,
): FloaterElbowBadgeTokens {
    val rawElbowBadgeBackground = when (sweep.accentBand) {
        DesktopAccentBand.PRIMARY -> if (isActive) colorScheme.secondary else colorScheme.tertiary
        DesktopAccentBand.SECONDARY -> if (isActive) colorScheme.tertiary else colorScheme.secondary
    }
    val elbowBadgePreferredFg = when (sweep.accentBand) {
        DesktopAccentBand.PRIMARY -> if (isActive) colorScheme.onSecondary else colorScheme.onTertiary
        DesktopAccentBand.SECONDARY -> if (isActive) colorScheme.onTertiary else colorScheme.onSecondary
    }
    val elbowBadgeVisible = isSweepDesk && sweep.showElbowBar
    val (elbowBadgeBackground, elbowBadgeSeparatorColor) = if (elbowBadgeVisible) {
        resolveLcarsElbowBadgeAndSeparator(
            rawBadgeBackground = rawElbowBadgeBackground,
            opaqueTitleBarBackground = opaqueTitleBarBackground,
            windowSurface = windowSurface,
            channelSeed = colorScheme.background,
            chromeFloor = chromeFloor,
            textFloor = textFloor,
        )
    } else {
        rawElbowBadgeBackground to Color.Unspecified
    }
    val elbowBadgeForeground = ColorContrast.bestOnColor(
        container = elbowBadgeBackground,
        preferred = elbowBadgePreferredFg,
        alternate = colorScheme.onSurface,
        minRatio = textFloor,
    )
    val elbowBadgeCapRadius = if (isSweepDesk) {
        effectiveTitleCapRadius.coerceAtMost(roundedTopCornerRadius)
    } else {
        effectiveTitleCapRadius
    }
    return FloaterElbowBadgeTokens(
        visible = elbowBadgeVisible,
        label = if (isActive) "LCARS" else "SYS",
        background = elbowBadgeBackground,
        foreground = elbowBadgeForeground,
        shape = lcars.floaterElbowBadgeShape(elbowBadgeCapRadius),
        letterSpacingEm = 0.10f,
        elbowWidth = sweep.elbowWidth,
        titleCapRadius = effectiveTitleCapRadius,
        accentBand = sweep.accentBand,
        separatorColor = elbowBadgeSeparatorColor,
        separatorWidth = if (elbowBadgeVisible) lcars.floaterElbowSeparatorWidth else 0.dp,
    )
}

/**
 * Resolves the LCARS floater elbow badge background and its vertical dark-channel separator color
 * such that the separator achieves at least [chromeFloor] against BOTH the elbow badge background
 * and [opaqueTitleBarBackground], while keeping the elbow badge background at least [chromeFloor]
 * against [windowSurface] and capable of supporting [textFloor] text contrast.
 */
private fun resolveLcarsElbowBadgeAndSeparator(
    rawBadgeBackground: Color,
    opaqueTitleBarBackground: Color,
    windowSurface: Color,
    channelSeed: Color,
    chromeFloor: Double,
    textFloor: Double,
): Pair<Color, Color> {
    val badge = rawBadgeBackground.copy(alpha = 1f)
    val titleBar = opaqueTitleBarBackground.copy(alpha = 1f)
    val surface = windowSurface.copy(alpha = 1f)
    val seed = channelSeed.copy(alpha = 1f)
    fun supportsText(color: Color): Boolean = maxOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, color),
        ColorContrast.contrastRatio(ColorContrast.BLACK, color),
    ) >= textFloor
    fun separatesBoth(separator: Color, candidateBadge: Color): Boolean = ColorContrast.contrastRatio(separator, titleBar) >= chromeFloor &&
        ColorContrast.contrastRatio(separator, candidateBadge) >= chromeFloor
    fun contrastsWithWindow(candidateBadge: Color): Boolean = ColorContrast.contrastRatio(candidateBadge, surface) >= chromeFloor

    // 1. Prefer the canonical dark LCARS channel when the raw badge already supports textFloor
    //    and clears chromeFloor against windowSurface.
    if (supportsText(badge) && contrastsWithWindow(badge)) {
        if (separatesBoth(seed, badge)) return badge to seed
        for (target in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
            for (step in 1..64) {
                val candidateSep = ColorContrast.blend(seed, target, step / 64f)
                if (separatesBoth(candidateSep, badge)) return badge to candidateSep
            }
        }
    }

    // 2. Choose a dark-preferred separator that clears chromeFloor against opaqueTitleBarBackground.
    val separator = resolveChannelAgainstSurface(
        seed = seed,
        surface = titleBar,
        chromeFloor = chromeFloor,
    )

    // 3. Minimally adjust the elbow badge background so it clears chromeFloor against both
    //    separator and windowSurface, and supports textFloor for its label foreground.
    val adjustedBadge = resolveBadgeAgainstSeparator(
        candidate = badge,
        separator = separator,
        windowSurface = surface,
        chromeFloor = chromeFloor,
        textFloor = textFloor,
    )
    return adjustedBadge to separator
}

private fun resolveChannelAgainstSurface(
    seed: Color,
    surface: Color,
    chromeFloor: Double,
): Color {
    if (ColorContrast.contrastRatio(seed, surface) >= chromeFloor) return seed
    for (target in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
        for (step in 1..64) {
            val candidate = ColorContrast.blend(seed, target, step / 64f)
            if (ColorContrast.contrastRatio(candidate, surface) >= chromeFloor) return candidate
        }
    }
    return if (ColorContrast.contrastRatio(ColorContrast.BLACK, surface) >=
        ColorContrast.contrastRatio(ColorContrast.WHITE, surface)
    ) {
        ColorContrast.BLACK
    } else {
        ColorContrast.WHITE
    }
}

private fun resolveBadgeAgainstSeparator(
    candidate: Color,
    separator: Color,
    windowSurface: Color,
    chromeFloor: Double,
    textFloor: Double,
): Color {
    fun supportsText(color: Color): Boolean = maxOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, color),
        ColorContrast.contrastRatio(ColorContrast.BLACK, color),
    ) >= textFloor
    fun passes(color: Color): Boolean = supportsText(color) &&
        ColorContrast.contrastRatio(color, separator) >= chromeFloor &&
        ColorContrast.contrastRatio(color, windowSurface) >= chromeFloor

    if (passes(candidate)) return candidate
    val sepLum = ColorContrast.relativeLuminance(separator)
    val targets = if (sepLum < 0.35) {
        listOf(ColorContrast.WHITE, ColorContrast.BLACK)
    } else {
        listOf(ColorContrast.BLACK, ColorContrast.WHITE)
    }
    for (target in targets) {
        for (step in 1..64) {
            val blended = ColorContrast.blend(candidate, target, step / 64f)
            if (passes(blended)) return blended
        }
    }
    val whiteScore = minOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, separator),
        ColorContrast.contrastRatio(ColorContrast.WHITE, windowSurface),
    )
    val blackScore = minOf(
        ColorContrast.contrastRatio(ColorContrast.BLACK, separator),
        ColorContrast.contrastRatio(ColorContrast.BLACK, windowSurface),
    )
    return if (whiteScore >= blackScore) {
        ColorContrast.WHITE
    } else {
        ColorContrast.BLACK
    }
}

private const val DEFAULT_TITLE_BAR_START_PADDING_DP = 9f
private const val DEFAULT_TITLE_BAR_END_PADDING_DP = 5f
private const val TITLE_2X_TOP_INSET_DP = 4f
private const val TITLE_CORNER_BREATHING_MARGIN_DP = 2f

private fun resolveFloaterTitleBarFocusShape(
    panelShape: Shape,
    isShaded: Boolean,
    roundedTopCornerRadius: Dp,
    chamferCutSize: Dp,
    asymmetricTopEndOnlyChamfer: Boolean = false,
): Shape = when {
    isShaded -> panelShape

    panelShape == RectangleShape -> RectangleShape

    roundedTopCornerRadius > 0.dp -> RoundedCornerShape(
        topStart = roundedTopCornerRadius,
        topEnd = roundedTopCornerRadius,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )

    chamferCutSize > 0.dp -> CutCornerShape(
        topStart = if (asymmetricTopEndOnlyChamfer) 0.dp else chamferCutSize,
        topEnd = chamferCutSize,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )

    else -> RectangleShape
}

/**
 * Computes horizontal titlebar padding from [roundedTopCornerRadius] so large-radius rounded
 * floaters clear `titleSmall` at 2.0x font scale (`y = 4.dp` inside a `48.dp` header) and keep
 * trailing caption buttons inside the corner arc, while preserving compact padding for small-radius
 * and non-rounded packs.
 */
private fun resolveRadiusAwareTitleBarPadding(roundedTopCornerRadius: Dp): PaddingValues {
    val radiusDp = roundedTopCornerRadius.value
    val chordInsetDp = if (radiusDp > TITLE_2X_TOP_INSET_DP) {
        val radicand = (2f * radiusDp * TITLE_2X_TOP_INSET_DP) - (TITLE_2X_TOP_INSET_DP * TITLE_2X_TOP_INSET_DP)
        radiusDp - sqrt(radicand)
    } else {
        0f
    }
    val requiredStartDp = ceil(chordInsetDp + TITLE_CORNER_BREATHING_MARGIN_DP)
    val extraInsetDp = (requiredStartDp - DEFAULT_TITLE_BAR_START_PADDING_DP).coerceAtLeast(0f)
    return PaddingValues(
        start = (DEFAULT_TITLE_BAR_START_PADDING_DP + extraInsetDp).dp,
        top = 0.dp,
        end = (DEFAULT_TITLE_BAR_END_PADDING_DP + extraInsetDp).dp,
        bottom = 0.dp,
    )
}

private const val PSP_XMB_SHEEN_PEAK_ALPHA = 0.18f

private fun compositeOverSrgb(foreground: Color, background: Color): Color {
    val alpha = foreground.alpha.coerceIn(0f, 1f)
    return Color(
        red = background.red + (foreground.red - background.red) * alpha,
        green = background.green + (foreground.green - background.green) * alpha,
        blue = background.blue + (foreground.blue - background.blue) * alpha,
        alpha = 1f,
    )
}

private fun pspXmbSheenPeakSurfaces(opaqueTitleBarBackground: Color): List<Color> {
    val peakStop = ColorContrast.WHITE.copy(alpha = PSP_XMB_SHEEN_PEAK_ALPHA)
    return listOf(
        ColorContrast.compositeOver(peakStop, opaqueTitleBarBackground),
        compositeOverSrgb(peakStop, opaqueTitleBarBackground),
    )
}

private fun buildFrostedTitleBarEnvelope(
    opaqueTitleBarBackground: Color,
    glossedComposited: Color,
    frostedEnvelope: List<Color>,
    isPspXmbChrome: Boolean,
): List<Color> = buildList(frostedEnvelope.size + if (isPspXmbChrome) 4 else 2) {
    add(opaqueTitleBarBackground)
    add(glossedComposited)
    addAll(frostedEnvelope)
    if (isPspXmbChrome) {
        addAll(pspXmbSheenPeakSurfaces(opaqueTitleBarBackground))
    }
}

/**
 * Resolves the minimum alpha in `[preferredAlpha, 1f]` for translucent floater titlebar action
 * buttons such that [foreground] composited over every surface in [backgrounds] meets WCAG 2.2 AA
 * [minRatio] (`>= 4.5:1`) under both Compose Oklab and sRGB `SrcOver` compositing, keeping
 * [preferredAlpha] (`0.85f`) untouched whenever it already clears the floor.
 */
private fun resolveActionButtonAlpha(
    foreground: Color,
    backgrounds: List<Color>,
    preferredAlpha: Float = 0.85f,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Float {
    val opaqueBackgrounds = backgrounds.map { it.copy(alpha = 1f) }.distinct()
    val opaqueFg = foreground.copy(alpha = 1f)
    val baseAlpha = preferredAlpha.coerceIn(0f, 1f)
    if (opaqueBackgrounds.isEmpty()) {
        return baseAlpha
    }
    fun passesAll(alpha: Float): Boolean {
        val translucentFg = opaqueFg.copy(alpha = alpha)
        return opaqueBackgrounds.all { opaqueBg ->
            ColorContrast.contrastRatio(
                ColorContrast.compositeOver(translucentFg, opaqueBg),
                opaqueBg,
            ) >= minRatio &&
                ColorContrast.compositedContrastRatio(translucentFg, opaqueBg) >= minRatio
        }
    }
    if (passesAll(baseAlpha)) {
        return baseAlpha
    }
    var lo = baseAlpha
    var hi = 1f
    repeat(16) {
        val mid = (lo + hi) * 0.5f
        if (passesAll(mid)) {
            hi = mid
        } else {
            lo = mid
        }
    }
    return hi
}
