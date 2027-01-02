package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.*
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.GlossedBackdropScope
import app.linkpoint.viewer.ui.components.LocalThemedSurfaceBackdropColor
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.PipBoyHeaderTelemetryRule
import app.linkpoint.viewer.ui.components.ProvideStandaloneModalSurfaceScope
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedFrostedGlassHost
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.WinampEqVisualizer
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.drawTopHairlineRule
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.pipBoyCornerBrackets
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

fun previewCardUsesShaderBackdrop(
    previewCardChrome: PreviewCardChrome,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): Boolean = when (previewCardChrome) {
    PreviewCardChrome.LIQUID_GLASS -> glassEnabled && !highContrast

    PreviewCardChrome.FRUTIGER_AERO_GLOSS -> !highContrast

    PreviewCardChrome.MAC_AQUA_PINSTRIPE,
    PreviewCardChrome.PSP_XMB_FROSTED,
    -> true

    PreviewCardChrome.BEVEL_3D,
    PreviewCardChrome.SWISS_HAIRLINE,
    PreviewCardChrome.ART_DECO_STEPPED,
    PreviewCardChrome.BRUTALIST_FRAME,
    PreviewCardChrome.SKEUOMORPH_TACTILE,
    PreviewCardChrome.CYBERPUNK_CHAMFER,
    PreviewCardChrome.STARGATE_COMMAND,
    PreviewCardChrome.LCARS_CAP,
    PreviewCardChrome.CRT_TERMINAL,
    PreviewCardChrome.METRO_FLAT,
    PreviewCardChrome.STANDARD,
    -> false
}

fun previewCardContainerColor(
    previewCardChrome: PreviewCardChrome,
    cardSurface: Color,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): Color {
    val promoteOpaque = (previewCardChrome == PreviewCardChrome.LIQUID_GLASS && (!glassEnabled || highContrast)) ||
        (previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS && highContrast)
    return when {
        previewCardUsesShaderBackdrop(previewCardChrome, glassEnabled, highContrast) -> Color.Transparent
        promoteOpaque && cardSurface != Color.Transparent -> cardSurface.copy(alpha = 1f)
        else -> cardSurface
    }
}

/**
 * Returns `true` when [LiveDesignPreviewCard] must draw the preview card's backdrop decoration
 * inside `Surface` content so `Surface`'s `previewShape` clips full-bounds geometry (such as
 * `MAC_AQUA`'s horizontal pinstripes or `PSP_XMB`'s silk wave ribbons) to the card's rounded
 * corners.
 */
fun previewCardAppliesBackdropInsideSurfaceClip(
    previewCardChrome: PreviewCardChrome,
): Boolean = when (previewCardChrome) {
    PreviewCardChrome.MAC_AQUA_PINSTRIPE,
    PreviewCardChrome.PSP_XMB_FROSTED,
    -> true

    PreviewCardChrome.LIQUID_GLASS,
    PreviewCardChrome.BEVEL_3D,
    PreviewCardChrome.FRUTIGER_AERO_GLOSS,
    PreviewCardChrome.SWISS_HAIRLINE,
    PreviewCardChrome.ART_DECO_STEPPED,
    PreviewCardChrome.BRUTALIST_FRAME,
    PreviewCardChrome.SKEUOMORPH_TACTILE,
    PreviewCardChrome.CYBERPUNK_CHAMFER,
    PreviewCardChrome.STARGATE_COMMAND,
    PreviewCardChrome.LCARS_CAP,
    PreviewCardChrome.CRT_TERMINAL,
    PreviewCardChrome.METRO_FLAT,
    PreviewCardChrome.STANDARD,
    -> false
}

fun previewCardBorder(
    previewLook: ResolvedLook,
    colorScheme: androidx.compose.material3.ColorScheme,
    @Suppress("UNUSED_PARAMETER") activeLayout: LayoutPack,
    glassEnabled: Boolean = true,
): BorderStroke? = when (previewLook.previewCardChrome) {
    PreviewCardChrome.LIQUID_GLASS -> if (glassEnabled && !previewLook.highContrast) null else previewLook.cardBorder

    PreviewCardChrome.FRUTIGER_AERO_GLOSS -> if (previewLook.highContrast) previewLook.cardBorder else null

    PreviewCardChrome.BEVEL_3D,
    PreviewCardChrome.ART_DECO_STEPPED,
    PreviewCardChrome.STARGATE_COMMAND,
    -> null

    PreviewCardChrome.BRUTALIST_FRAME -> previewLook.borderStroke()

    PreviewCardChrome.SWISS_HAIRLINE,
    PreviewCardChrome.SKEUOMORPH_TACTILE,
    PreviewCardChrome.METRO_FLAT,
    PreviewCardChrome.STANDARD,
    -> previewLook.cardBorder

    PreviewCardChrome.CYBERPUNK_CHAMFER -> previewLook.borderStroke(colorScheme.primary, width = 1.5.dp)

    PreviewCardChrome.LCARS_CAP -> previewLook.borderStroke(previewLook.cardAccentBarColor, width = previewLook.controlBorderWidth)

    PreviewCardChrome.CRT_TERMINAL ->
        previewLook.borderStroke(colorScheme.primary, width = previewLook.controlBorderWidth)

    PreviewCardChrome.MAC_AQUA_PINSTRIPE -> previewLook.borderStroke(previewLook.controlBorder, width = 1.dp)

    PreviewCardChrome.PSP_XMB_FROSTED ->
        previewLook.borderStroke(ColorContrast.resolveXmbFrostedCardBorder(colorScheme), width = 1.dp)
}

fun previewCardTopRuleWidth(previewLook: ResolvedLook): Dp = if (previewLook.previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE) {
    previewLook.cardTopRuleWidth
} else {
    0.dp
}

fun previewCardUsesEditorialInkRules(
    previewCardChrome: PreviewCardChrome,
    navChrome: NavChrome,
): Boolean = previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE && navChrome == NavChrome.BOTTOM_EDITORIAL

fun previewCardUsesHairlineInnerFrame(
    previewCardChrome: PreviewCardChrome,
    navChrome: NavChrome,
): Boolean = (
    previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE &&
        (navChrome == NavChrome.SWISS_GRID || navChrome == NavChrome.BOTTOM_EDITORIAL)
    ) ||
    (previewCardChrome == PreviewCardChrome.ART_DECO_STEPPED && navChrome == NavChrome.LEFT_RAIL)

fun previewCardInnerUseDefaultBorder(
    outerCardIsFrostedHost: Boolean,
    useHairlineInnerFrame: Boolean,
    cardStyle: CardStyle,
): Boolean = (outerCardIsFrostedHost && !useHairlineInnerFrame) ||
    (useHairlineInnerFrame && cardStyle == CardStyle.RULE)

fun resolveArtDecoPreviewSurfaceBackground(
    hostBackdropColor: Color?,
    cardColor: Color,
    fallbackBackground: Color,
): Color = hostBackdropColor
    ?.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
    ?: cardColor.takeIf { it != Color.Unspecified && it != Color.Transparent && it.alpha > 0f }
    ?: fallbackBackground

fun previewCardInnerContainerColor(
    useEditorialInkRules: Boolean,
    colorScheme: ColorScheme,
    previewCardChrome: PreviewCardChrome = PreviewCardChrome.STANDARD,
    highContrast: Boolean = false,
): Color = when {
    useEditorialInkRules -> Color.Transparent
    previewCardChrome == PreviewCardChrome.BRUTALIST_FRAME -> colorScheme.surfaceContainer
    previewCardChrome == PreviewCardChrome.SKEUOMORPH_TACTILE -> colorScheme.surfaceBright
    highContrast -> colorScheme.surfaceBright
    else -> colorScheme.surfaceBright.copy(alpha = 0.85f)
}

fun previewCardInnerBorder(
    useEditorialInkRules: Boolean,
    previewLook: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean = true,
): BorderStroke? = when {
    useEditorialInkRules -> null

    previewLook.previewCardChrome == PreviewCardChrome.LIQUID_GLASS &&
        glassEnabled &&
        !previewLook.highContrast -> null

    previewLook.previewCardChrome == PreviewCardChrome.BRUTALIST_FRAME -> previewLook.borderStroke(
        color = colorScheme.outlineVariant,
        width = previewLook.controlBorderWidth,
        containerColor = colorScheme.surfaceContainer,
        enforceMinWidth = true,
    )

    else -> {
        val innerContainerColor = previewCardInnerContainerColor(
            useEditorialInkRules = false,
            colorScheme = colorScheme,
            previewCardChrome = previewLook.previewCardChrome,
            highContrast = previewLook.highContrast,
        )
        val borderColor = if (previewLook.chromeProfile == ChromeProfile.TERMINAL_CRT) {
            colorScheme.primary
        } else {
            colorScheme.outlineVariant
        }
        previewLook.borderStroke(
            color = borderColor,
            containerColor = innerContainerColor,
        )
    }
}

fun previewCardTitleStyle(
    useEditorialInkRules: Boolean,
    activeLayout: LayoutPack,
    typography: Typography,
): TextStyle = if (useEditorialInkRules) {
    LayoutPacks.editorialMastheadTitleStyle(activeLayout, typography)
} else {
    typography.labelLarge
}

private fun resolvePreviewLook(
    activeLayout: LayoutPack,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    ambientLook: ResolvedLook,
    highContrast: Boolean,
    effectiveGlassEnabled: Boolean,
    ambientGlassEnabled: Boolean,
): ResolvedLook = if (
    ambientLook.layoutKey == activeLayout.key &&
    ambientLook.highContrast == highContrast &&
    ambientGlassEnabled == effectiveGlassEnabled
) {
    ambientLook
} else {
    LookResolver.resolve(
        layout = activeLayout,
        colorScheme = colorScheme,
        extra = extra,
        highContrast = highContrast,
        glassEnabled = effectiveGlassEnabled,
    )
}

internal val PreviewAeroGlossHostActiveKey: SemanticsPropertyKey<Boolean> =
    SemanticsPropertyKey("PreviewAeroGlossHostActive")

/** Live visual card showing the currently selected Layout Pack × Palette and optional CRT overlay. */
@Composable
fun LiveDesignPreviewCard(
    activeLayout: LayoutPack,
    activePalette: PaletteDef,
    crtEffectsEnabled: Boolean,
    glassEffectsEnabled: Boolean,
    crtPausedByPowerPolicy: Boolean = false,
    glassPausedByPowerPolicy: Boolean = false,
    largeTypeEnabled: Boolean = false,
    crtPausedByReducedMotion: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current
    val reducedMotion = rememberReducedMotionEnabled()
    val previewTypography = remember(activeLayout.key, largeTypeEnabled) {
        LayoutPacks.typographyFor(activeLayout, largeTypeEnabled)
    }
    val chrome = activeLayout.navChrome
    val ambientGlassEnabled = LocalGlassEffectsEnabled.current
    val effectiveGlassEnabled = glassEffectsEnabled && !glassPausedByPowerPolicy && !highContrast
    val previewLook = remember(activeLayout, cs, lp, look, highContrast, effectiveGlassEnabled, ambientGlassEnabled) {
        resolvePreviewLook(activeLayout, cs, lp, look, highContrast, effectiveGlassEnabled, ambientGlassEnabled)
    }
    val previewShape = previewLook.cardShape
    val isPipBoy = chrome == NavChrome.PIP_BOY
    val supportsGlass = chrome.supportsGlassEffects()
    val crtStatus = resolveCrtStatus(
        crtEffectsEnabled = crtEffectsEnabled,
        crtPausedByPowerPolicy = crtPausedByPowerPolicy,
        highContrast = highContrast,
        reducedMotion = reducedMotion,
        crtPausedByReducedMotion = crtPausedByReducedMotion,
    )
    val effectiveCrtEnabled = crtStatus == CrtStatus.ON
    val useEditorialInkRules = previewCardUsesEditorialInkRules(previewLook.previewCardChrome, chrome)
    val useHairlineInnerFrame = previewCardUsesHairlineInnerFrame(previewLook.previewCardChrome, chrome)
    val cardColor = previewCardContainerColor(
        previewCardChrome = previewLook.previewCardChrome,
        cardSurface = previewLook.cardSurface,
        glassEnabled = effectiveGlassEnabled,
        highContrast = highContrast,
    )

    val cardModifier = when (previewLook.previewCardChrome) {
        PreviewCardChrome.LIQUID_GLASS -> Modifier.fillMaxWidth()

        PreviewCardChrome.BEVEL_3D -> {
            val retroBevel = previewLook.retroControlBevel
            Modifier
                .fillMaxWidth()
                .bevel3DFrame(
                    raised = retroBevel.raisedPolarity,
                    thickness = if (retroBevel.enabled) retroBevel.thickness else 2.dp,
                    doubleBevel = retroBevel.doubleBevel,
                )
        }

        PreviewCardChrome.FRUTIGER_AERO_GLOSS -> if (!highContrast) {
            Modifier
                .fillMaxWidth()
                .frutigerAeroGloss(cornerRadius = activeLayout.cornerMedium, tint = cs.surfaceContainerHigh)
        } else {
            Modifier.fillMaxWidth()
        }

        PreviewCardChrome.ART_DECO_STEPPED -> {
            val hostBackdropColor = LocalThemedSurfaceBackdropColor.current
            Modifier
                .fillMaxWidth()
                .artDecoSteppedFrame(
                    metallic = activePalette.effects?.metallic,
                    fallbackAccent = cs.primary,
                    surfaceBackground = resolveArtDecoPreviewSurfaceBackground(
                        hostBackdropColor = hostBackdropColor,
                        cardColor = cardColor,
                        fallbackBackground = cs.background,
                    ),
                )
        }

        PreviewCardChrome.SWISS_HAIRLINE -> if (useEditorialInkRules) {
            Modifier
                .fillMaxWidth()
                .drawTopHairlineRule(width = 1.dp, color = previewLook.headerDividerColor)
                .drawWithContent {
                    drawContent()
                    val rulePx = 1.dp.toPx()
                    drawRect(
                        color = previewLook.headerDividerColor,
                        topLeft = Offset(0f, size.height - rulePx),
                        size = Size(size.width, rulePx),
                    )
                }
        } else {
            Modifier.fillMaxWidth()
        }

        PreviewCardChrome.STARGATE_COMMAND -> {
            val effectiveHighContrast = highContrast || previewLook.highContrast
            val tactical = stargateTacticalColors(
                colorScheme = cs,
                accentColor = cs.primary,
                surfaceBackground = cardColor,
                highContrast = effectiveHighContrast,
            )
            Modifier
                .fillMaxWidth()
                .stargateTacticalFrame(
                    borderColor = tactical.border,
                    chevronColor = tactical.chevronActive,
                    chamferSize = resolveChamferCutSize(activeLayout, ChamferSurfaceRole.CARD),
                    sideChevronColor = tactical.chevronSide,
                    highContrast = effectiveHighContrast,
                )
        }

        PreviewCardChrome.CYBERPUNK_CHAMFER -> {
            Modifier
                .fillMaxWidth()
                .cyberpunkTacticalFrameForSurface(
                    accentColor = cs.primary,
                    containerColor = cardColor,
                    colorScheme = cs,
                    cutSize = resolveChamferCutSize(activeLayout, ChamferSurfaceRole.CARD),
                    highContrast = previewLook.highContrast,
                )
        }

        PreviewCardChrome.SKEUOMORPH_TACTILE ->
            Modifier
                .fillMaxWidth()
                .roundedTactileBevel(
                    cornerRadius = activeLayout.cornerMedium,
                    raised = true,
                    drawRim = false,
                )

        PreviewCardChrome.CRT_TERMINAL -> {
            val effectiveHighContrast = highContrast || previewLook.highContrast
            val opaqueCardColor = if (cardColor.alpha < 1f) {
                cardColor.compositeOver(cs.surface)
            } else {
                cardColor
            }.copy(alpha = 1f)
            Modifier
                .fillMaxWidth()
                .pipBoyCornerBrackets(
                    color = resolvePipBoyTacticalAccentColor(
                        accentColor = cs.primary,
                        surfaceBackground = opaqueCardColor,
                        highContrast = effectiveHighContrast,
                    ),
                )
        }

        PreviewCardChrome.MAC_AQUA_PINSTRIPE,
        PreviewCardChrome.PSP_XMB_FROSTED,
        PreviewCardChrome.BRUTALIST_FRAME,
        PreviewCardChrome.LCARS_CAP,
        PreviewCardChrome.METRO_FLAT,
        PreviewCardChrome.STANDARD,
        -> Modifier.fillMaxWidth()
    }

    val cardBorder = previewCardBorder(
        previewLook = previewLook,
        colorScheme = cs,
        activeLayout = activeLayout,
        glassEnabled = effectiveGlassEnabled,
    )
    val topRuleWidth = previewCardTopRuleWidth(previewLook)
    val cardElevation = when (previewLook.previewCardChrome) {
        PreviewCardChrome.SKEUOMORPH_TACTILE,
        PreviewCardChrome.STARGATE_COMMAND,
        PreviewCardChrome.CYBERPUNK_CHAMFER,
        -> previewLook.cardElevation

        else -> 0.dp
    }

    val outerCardIsFrostedHost = previewLook.previewCardChrome == PreviewCardChrome.LIQUID_GLASS && effectiveGlassEnabled
    val outerCardIsAeroGlossHost = previewLook.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS && !highContrast
    val isFrostedPreview = previewLook.surfaceTreatment == SurfaceTreatment.FROSTED && effectiveGlassEnabled

    MaterialTheme(
        colorScheme = cs,
        shapes = MaterialTheme.shapes,
        typography = previewTypography,
    ) {
        CompositionLocalProvider(
            LocalCrtEffectsEnabled provides effectiveCrtEnabled,
            LocalCrtStatus provides crtStatus,
            LocalGlassEffectsEnabled provides effectiveGlassEnabled,
            LocalLinkpointLook provides previewLook,
            LocalLinkpointLayout provides activeLayout,
        ) {
            ProvideStandaloneModalSurfaceScope {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    ThemedFrostedGlassHost(
                        active = outerCardIsFrostedHost,
                        cornerRadius = activeLayout.cornerMedium,
                        glassAlpha = 0.80f,
                        refractionStrength = 1.0f,
                        containerTint = cs.surfaceContainerHigh,
                        rawContentColor = previewLook.liquidGlassForeground,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            shape = previewShape,
                            containerColor = cardColor,
                            contentColor = if (outerCardIsFrostedHost) LocalContentColor.current else null,
                            border = cardBorder,
                            useDefaultBorder = false,
                            tonalElevation = cardElevation,
                            shadowElevation = if (previewLook.highContrast) {
                                0.dp
                            } else {
                                cardElevation
                            },
                            applySurfaceTreatment = false,
                            modifier = cardModifier.testTag("appearance_live_preview_card"),
                        ) {
                            CompositionLocalProvider(LocalAeroGlossHost provides outerCardIsAeroGlossHost) {
                                GlossedBackdropScope(
                                    active = outerCardIsAeroGlossHost,
                                    containerColor = cs.surfaceContainerHigh,
                                ) {
                                    val clippedBackdropModifier = if (
                                        previewCardAppliesBackdropInsideSurfaceClip(previewLook.previewCardChrome) &&
                                        previewLook.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE
                                    ) {
                                        Modifier.macAquaPinstripe()
                                    } else {
                                        Modifier
                                    }
                                    Box(modifier = Modifier.fillMaxWidth().then(clippedBackdropModifier)) {
                                        if (
                                            previewCardAppliesBackdropInsideSurfaceClip(previewLook.previewCardChrome) &&
                                            previewLook.previewCardChrome == PreviewCardChrome.PSP_XMB_FROSTED
                                        ) {
                                            XmbSilkWaveBackdrop(
                                                modifier = Modifier.matchParentSize(),
                                                animate = false,
                                                testTag = "appearance_live_preview_xmb_wave",
                                            )
                                        }
                                        if (topRuleWidth > 0.dp && !useEditorialInkRules) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(topRuleWidth)
                                                    .drawTopHairlineRule(
                                                        width = topRuleWidth,
                                                        color = previewLook.headerDividerColor,
                                                    )
                                                    .align(Alignment.TopCenter)
                                                    .testTag("appearance_live_preview_top_rule"),
                                            )
                                        }
                                        val previewPad = activeLayout.spacingUnit.coerceIn(10.dp, 16.dp)
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(previewPad),
                                            verticalArrangement = Arrangement.spacedBy(activeLayout.look.gap.coerceIn(6.dp, 16.dp)),
                                        ) {
                                            val innerContainerColor = previewCardInnerContainerColor(
                                                useEditorialInkRules = useHairlineInnerFrame,
                                                colorScheme = cs,
                                                previewCardChrome = previewLook.previewCardChrome,
                                                highContrast = previewLook.highContrast,
                                            )
                                            val opaqueInnerContainerColor = if (innerContainerColor.alpha < 1f) {
                                                innerContainerColor.compositeOver(cardColor.takeIf { it.alpha > 0f } ?: cs.surface)
                                            } else {
                                                innerContainerColor
                                            }.copy(alpha = 1f)
                                            val innerCardSeesAeroGlossHost = LocalAeroGlossHost.current
                                            ThemedSurface(
                                                role = ThemedSurfaceRole.CARD,
                                                shape = previewLook.cardShape,
                                                containerColor = innerContainerColor,
                                                contentColor = if (isFrostedPreview && !outerCardIsFrostedHost) previewLook.liquidGlassForeground else null,
                                                border = previewCardInnerBorder(
                                                    useEditorialInkRules = useHairlineInnerFrame,
                                                    previewLook = previewLook,
                                                    colorScheme = cs,
                                                    glassEnabled = effectiveGlassEnabled,
                                                ),
                                                useDefaultBorder = previewCardInnerUseDefaultBorder(
                                                    outerCardIsFrostedHost = outerCardIsFrostedHost,
                                                    useHairlineInnerFrame = useHairlineInnerFrame,
                                                    cardStyle = previewLook.look.card,
                                                ),
                                                applySurfaceTreatment = !useHairlineInnerFrame,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .semantics { this[PreviewAeroGlossHostActiveKey] = innerCardSeesAeroGlossHost }
                                                    .then(
                                                        when {
                                                            useEditorialInkRules -> Modifier.testTag("appearance_live_preview_editorial_frame")

                                                            previewLook.previewCardChrome == PreviewCardChrome.SWISS_HAIRLINE &&
                                                                useHairlineInnerFrame ->
                                                                Modifier.testTag("appearance_live_preview_swiss_frame")

                                                            previewLook.previewCardChrome == PreviewCardChrome.ART_DECO_STEPPED &&
                                                                useHairlineInnerFrame ->
                                                                Modifier.testTag("appearance_live_preview_art_deco_frame")

                                                            previewLook.previewCardChrome == PreviewCardChrome.BRUTALIST_FRAME ->
                                                                Modifier.testTag("appearance_live_preview_brutalist_frame")

                                                            else -> Modifier.testTag("appearance_live_preview_inner_card")
                                                        },
                                                    ),
                                            ) {
                                                val contentCs = MaterialTheme.colorScheme
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = previewPad, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                                ) {
                                                    LayoutWireframePreview(
                                                        chrome = chrome,
                                                        selected = true,
                                                        modifier = Modifier
                                                            .size(width = 72.dp, height = 48.dp)
                                                            .testTag("appearance_live_preview_wireframe"),
                                                    )
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                    ) {
                                                        val activeLayoutName = activeLayout.localizedName()
                                                        val activePaletteName = activePalette.localizedName()
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                                        ) {
                                                            if (chrome == NavChrome.MAC_AQUA) {
                                                                MacAquaTrafficLights()
                                                            }
                                                            val useBracketedTitle = isPipBoy || chrome == NavChrome.BOTTOM_TERMINAL
                                                            val rawPreviewTitle = "$activeLayoutName · $activePaletteName"
                                                            val titleStyle = previewCardTitleStyle(
                                                                useEditorialInkRules = useEditorialInkRules,
                                                                activeLayout = activeLayout,
                                                                typography = MaterialTheme.typography,
                                                            )
                                                            Text(
                                                                text = SettingsThemeStyle.formatTitle(
                                                                    if (useBracketedTitle) "[ $rawPreviewTitle ]" else rawPreviewTitle,
                                                                    activeLayout,
                                                                ),
                                                                style = titleStyle,
                                                                fontWeight = if (useEditorialInkRules) titleStyle.fontWeight else FontWeight.Bold,
                                                                color = resolveFrostedAccentInk(
                                                                    isFrosted = isFrostedPreview,
                                                                    look = previewLook,
                                                                    fallback = contentCs.primary,
                                                                ),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier
                                                                    .weight(1f)
                                                                    .then(
                                                                        if (useBracketedTitle) {
                                                                            Modifier.semantics { contentDescription = rawPreviewTitle }
                                                                        } else {
                                                                            Modifier
                                                                        },
                                                                    )
                                                                    .testTag("appearance_live_preview_title"),
                                                            )
                                                        }
                                                        Text(
                                                            text = activeLayout.localizedSubtitle(),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = resolveFrostedSecondaryInk(
                                                                isFrosted = isFrostedPreview,
                                                                look = previewLook,
                                                                fallback = contentCs.onSurfaceVariant,
                                                            ),
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        LiveDesignPreviewHeaderAccent(
                                                            chrome = chrome,
                                                            contentCs = contentCs,
                                                            opaqueInnerContainerColor = opaqueInnerContainerColor,
                                                            highContrast = previewLook.highContrast,
                                                        )
                                                        FlowRow(
                                                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                        ) {
                                                            SettingsAccentBadge(text = stringResource(activePalette.family().labelRes), accent = contentCs.secondary)
                                                            if (LayoutPacks.isCanonical(activeLayout.key)) {
                                                                SettingsAccentBadge(text = stringResource(FeatureSettingsR.string.shell_appearance_canonical_badge), accent = contentCs.primary)
                                                            }
                                                            if (largeTypeEnabled) {
                                                                SettingsAccentBadge(
                                                                    text = stringResource(FeatureSettingsR.string.settings_large_type_badge_on),
                                                                    accent = contentCs.primary,
                                                                )
                                                            }
                                                            when {
                                                                isPipBoy -> {
                                                                    SettingsAccentBadge(
                                                                        text = stringResource(
                                                                            when (crtStatus) {
                                                                                CrtStatus.PAUSED_POWER, CrtStatus.PAUSED_A11Y ->
                                                                                    ViewerResourceBridge.stringResByName("settings_appearance_badge_crt_paused", "CRT PAUSED")

                                                                                CrtStatus.ON ->
                                                                                    ViewerResourceBridge.stringResByName("settings_appearance_badge_crt_on", "CRT ON")

                                                                                CrtStatus.OFF, CrtStatus.SUPPRESSED_VIEWPORT ->
                                                                                    ViewerResourceBridge.stringResByName("settings_appearance_badge_crt_off", "CRT OFF")
                                                                            },
                                                                        ),
                                                                        accent = when (crtStatus) {
                                                                            CrtStatus.PAUSED_POWER, CrtStatus.PAUSED_A11Y -> lp.warn
                                                                            CrtStatus.ON -> lp.ok
                                                                            CrtStatus.OFF, CrtStatus.SUPPRESSED_VIEWPORT -> contentCs.onSurfaceVariant
                                                                        },
                                                                    )
                                                                }

                                                                supportsGlass -> {
                                                                    val glassPaused = glassPausedByPowerPolicy || (glassEffectsEnabled && highContrast)
                                                                    SettingsAccentBadge(
                                                                        text = stringResource(
                                                                            when {
                                                                                glassPaused ->
                                                                                    ViewerResourceBridge.stringResByName("settings_appearance_badge_glass_paused", "GLASS PAUSED")

                                                                                effectiveGlassEnabled ->
                                                                                    ViewerResourceBridge.stringResByName("settings_appearance_badge_glass_on", "GLASS ON")

                                                                                else -> ViewerResourceBridge.stringResByName("settings_appearance_badge_glass_off", "GLASS OFF")
                                                                            },
                                                                        ),
                                                                        accent = when {
                                                                            glassPaused -> lp.warn
                                                                            effectiveGlassEnabled -> lp.info
                                                                            else -> contentCs.onSurfaceVariant
                                                                        },
                                                                    )
                                                                }

                                                                else -> SettingsAccentBadge(
                                                                    text = stringResource(
                                                                        if (if (activePalette.isDynamicPalette()) lp.isLight else activePalette.light) {
                                                                            ViewerResourceBridge.stringResByName("enum_palette_family_daylight", "Daylight")
                                                                        } else {
                                                                            FeatureSettingsR.string.settings_appearance_mode_dark
                                                                        },
                                                                    ),
                                                                    accent = lp.info,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            if (activeLayout.look.chips) {
                                                LiveDesignPreviewChipsRow(
                                                    activeLayout = activeLayout,
                                                    previewLook = previewLook,
                                                )
                                            }
                                        }
                                        if (isPipBoy && effectiveCrtEnabled) {
                                            CrtScanlineOverlay(
                                                enabled = true,
                                                modifier = Modifier.matchParentSize(),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    LiveDesignProfileSummaryRow(activeLayout = activeLayout)
                }
            }
        }
    }
}

@Composable
private fun LiveDesignPreviewHeaderAccent(
    chrome: NavChrome,
    contentCs: ColorScheme,
    opaqueInnerContainerColor: Color,
    highContrast: Boolean,
) {
    if (chrome == NavChrome.WINAMP_CLASSIC) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("appearance_live_preview_winamp_eq_well")
                .background(contentCs.background)
                .bevel3DFrame(sunken = true, doubleBevel = false)
                .padding(
                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
        ) {
            // Omitted levels is intentional here: appearance picker renders a static theme preview.
            WinampEqVisualizer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp),
                bars = 12,
            )
        }
    } else if (chrome == NavChrome.STARGATE_COMMAND) {
        StargateChevronTelemetryAccent(
            activeIndex = 2,
            accentColor = contentCs.primary,
            surfaceBackground = opaqueInnerContainerColor,
            highContrast = highContrast,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .testTag("appearance_live_preview_stargate_chevron_accent"),
        )
    } else if (chrome == NavChrome.PIP_BOY) {
        PipBoyHeaderTelemetryRule(
            activeIndex = 2,
            accentColor = contentCs.primary,
            surfaceBackground = opaqueInnerContainerColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .testTag("appearance_live_preview_pipboy_telemetry_rule"),
        )
    }
}

@Composable
private fun LiveDesignPreviewChipsRow(
    activeLayout: LayoutPack,
    previewLook: ResolvedLook,
) {
    val chipsSeeAeroGlossHost = LocalAeroGlossHost.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this[PreviewAeroGlossHostActiveKey] = chipsSeeAeroGlossHost }
            .testTag("appearance_preview_chips"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val previewChips = listOf(
            viewerStringResource("settings_appearance_preview_chip_nearby", "Nearby"),
            viewerStringResource("settings_appearance_preview_chip_friends", "Friends"),
            viewerStringResource("settings_appearance_preview_chip_groups", "Groups"),
        )
        previewChips.forEachIndexed { idx, chipLabel ->
            val isSelectedChip = idx == 0
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = previewLook.chipShape,
                containerColor = if (isSelectedChip) {
                    previewLook.chipActiveContainer
                } else {
                    previewLook.chipInactiveContainer
                },
                border = previewLook.borderStroke(
                    color = if (isSelectedChip) {
                        previewLook.chipActiveContainer
                    } else {
                        previewLook.chipBorderColor
                    },
                ),
            ) {
                Text(
                    text = SettingsThemeStyle.formatTitle(chipLabel, activeLayout),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelectedChip) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelectedChip) {
                        previewLook.chipActiveContent
                    } else {
                        previewLook.chipInactiveContent
                    },
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.listSpacing,
                        vertical = LocalLinkpointDensity.current.microSpacing,
                    ),
                )
            }
        }
    }
}

@Composable
private fun LiveDesignProfileSummaryRow(
    activeLayout: LayoutPack,
) {
    val cs = MaterialTheme.colorScheme
    val summarySeesAeroGlossHost = LocalAeroGlossHost.current
    ThemedFlowActionRow(
        modifier = Modifier
            .padding(horizontal = LocalLinkpointDensity.current.microSpacing)
            .semantics { this[PreviewAeroGlossHostActiveKey] = summarySeesAeroGlossHost }
            .testTag("appearance_v3_profile_summary"),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.settings_appearance_corners_value, stringResource(activeLayout.cornerProfile.labelRes)),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
        Text(
            text = "·",
            style = MaterialTheme.typography.labelSmall,
            color = cs.outlineVariant,
        )
        Text(
            text = stringResource(FeatureSettingsR.string.settings_appearance_density_value, stringResource(activeLayout.densityProfile.labelRes)),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
        Text(
            text = "·",
            style = MaterialTheme.typography.labelSmall,
            color = cs.outlineVariant,
        )
        Text(
            text = stringResource(FeatureSettingsR.string.settings_appearance_motion_value, stringResource(activeLayout.motionProfile.labelRes)),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}
