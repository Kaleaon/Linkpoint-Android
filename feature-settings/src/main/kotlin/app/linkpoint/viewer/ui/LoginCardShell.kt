package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LoginHeaderStyle
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveChamferCutSize
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.pipBoyTacticalPanelFrame
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceCornerGeometry
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun LoginHandoffBanner(
    host: ViewerHost,
) {
    val handoff by host.pendingHandoffSession.collectAsStateWithLifecycle()
    val localHandoffReleaseEnabled by host.localHandoffReleaseEnabled.collectAsStateWithLifecycle()
    val active = handoff ?: return
    val cs = MaterialTheme.colorScheme
    val handoffText = when {
        active.hasLocalReleaseToken && localHandoffReleaseEnabled ->
            stringResource(FeatureSettingsR.string.shell_login_handoff_banner_local)

        !active.regionName.isNullOrBlank() ->
            stringResource(FeatureSettingsR.string.shell_login_handoff_banner_region, active.regionName.orEmpty(), active.tab)

        else ->
            stringResource(FeatureSettingsR.string.shell_login_handoff_banner_tab, active.tab)
    }
    ThemedInlineStatusBanner(
        message = handoffText,
        tone = StatusBadgeTone.PRIMARY,
        icon = LinkpointIcons.Status.Info,
        liveRegionMode = null,
        modifier = Modifier.testTag("login_handoff_banner"),
    )
}

@Composable
fun LoginCardShell(
    layout: app.linkpoint.viewer.theme.LayoutPack,
    look: app.linkpoint.viewer.theme.ResolvedLook,
    glassEnabled: Boolean,
    modifier: Modifier = Modifier,
    headerContent: (@Composable ColumnScope.() -> Unit)? = null,
    formContent: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isMacAquaWindowCard = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN ||
        look.loginHeaderStyle == LoginHeaderStyle.MAC_AQUA_TITLEBAR ||
        layout.navChrome == NavChrome.MAC_AQUA
    if (isMacAquaWindowCard) {
        val porcelainContainerColor = look.cardSurface.copy(alpha = 1f)
        val porcelainOwnsFill = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
        val cardModifier = if (porcelainOwnsFill) {
            val porcelainCornerGeometry = resolveThemedSurfaceCornerGeometry(
                shape = look.cardShape,
                role = ThemedSurfaceRole.CARD,
                layout = layout,
            )
            modifier
                .then(
                    if (look.cardElevation > 0.dp) {
                        Modifier.shadow(elevation = look.cardElevation, shape = look.cardShape, clip = false)
                    } else {
                        Modifier
                    },
                )
                .macAquaPorcelainSurface(
                    cornerRadius = porcelainCornerGeometry.effectiveCornerRadius,
                    bottomCornerRadius = porcelainCornerGeometry.effectiveBottomCornerRadius,
                    cornerRadii = porcelainCornerGeometry.asymmetricCornerRadii,
                    containerColor = porcelainContainerColor,
                    paintBaseFill = true,
                )
        } else {
            modifier
        }
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = cardModifier,
            shape = look.cardShape,
            containerColor = if (porcelainOwnsFill) Color.Transparent else porcelainContainerColor,
            contentColor = look.cardContentColor,
            border = look.cardBorder,
            useDefaultBorder = false,
            tonalElevation = if (porcelainOwnsFill) 0.dp else Dp.Unspecified,
            shadowElevation = if (porcelainOwnsFill) 0.dp else look.cardElevation,
            applySurfaceTreatment = false,
            backdropColor = if (porcelainOwnsFill) porcelainContainerColor else null,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (headerContent != null) {
                    headerContent()
                    ThemedHorizontalDivider()
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(look.densityTokens.controlHorizontalPadding),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
                    content = formContent,
                )
            }
        }
        return
    }
    when (look.look.card) {
        CardStyle.FLAT -> {
            Column(
                modifier = modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                content = formContent,
            )
        }

        CardStyle.RULE -> {
            val isSwissGridRule = look.loginHeaderStyle == LoginHeaderStyle.SWISS_GRID_RULE
            Column(modifier = modifier) {
                if (look.loginHeaderStyle != LoginHeaderStyle.ART_DECO_RULE && !isSwissGridRule) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(look.cardTopRuleWidth.coerceAtLeast(1.dp))
                            .background(look.headerDividerColor)
                            .testTag("login_card_shell_top_rule"),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = if (isSwissGridRule) 0.dp else 2.dp,
                            top = if (isSwissGridRule) 0.dp else look.densityTokens.cardContentPadding.calculateTopPadding(),
                            end = if (isSwissGridRule) 0.dp else 2.dp,
                            bottom = if (isSwissGridRule) {
                                look.densityTokens.cardContentPadding.calculateBottomPadding()
                            } else {
                                look.densityTokens.cardContentPadding.calculateTopPadding()
                            },
                        ),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
                    content = formContent,
                )
            }
        }

        CardStyle.FROSTED, CardStyle.SOFT -> {
            val effectiveGlassEnabled = glassEnabled && !look.highContrast
            val lp = LocalLinkpoint.current
            val effectiveLook = remember(layout, cs, lp, look, effectiveGlassEnabled) {
                if (effectiveGlassEnabled || look.hudOverlaySurfaceAlpha >= 1f) {
                    look
                } else {
                    LookResolver.resolve(
                        layout = layout,
                        colorScheme = cs,
                        extra = lp,
                        highContrast = look.highContrast,
                        glassEnabled = false,
                    )
                }
            }
            CompositionLocalProvider(
                LocalLinkpointLayout provides layout,
                LocalLinkpointLook provides effectiveLook,
                LocalGlassEffectsEnabled provides effectiveGlassEnabled,
                LocalHighContrastEnabled provides (LocalHighContrastEnabled.current || look.highContrast),
            ) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    modifier = modifier,
                    shape = effectiveLook.cardShape,
                    containerColor = effectiveLook.cardSurface,
                    contentColor = effectiveLook.cardContentColor,
                    border = null,
                    useDefaultBorder = true,
                    shadowElevation = effectiveLook.cardElevation,
                    applySurfaceTreatment = true,
                ) {
                    Column(
                        modifier = Modifier.padding(LocalLinkpointDensity.current.controlHorizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                        content = formContent,
                    )
                }
            }
        }

        CardStyle.GLOSS -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = modifier,
                shape = look.cardShape,
                containerColor = cs.surfaceContainerHigh,
                contentColor = look.cardContentColor,
                border = if (glassEnabled) null else look.cardBorder,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                shadowElevation = look.cardElevation,
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                    content = formContent,
                )
            }
        }

        CardStyle.BEVEL -> {
            val isSharp = LookResolver.isSharpBevel(layout) || layout.navChrome == NavChrome.WIN95_CLASSIC
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = modifier,
                shape = look.cardShape,
                containerColor = look.cardSurface,
                contentColor = look.cardContentColor,
                border = if (isSharp) null else look.cardBorder,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                shadowElevation = look.cardElevation,
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                    content = formContent,
                )
            }
        }

        CardStyle.CRT -> {
            val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
            val bracketColor = resolvePipBoyTacticalAccentColor(
                accentColor = cs.primary,
                surfaceBackground = look.cardSurface,
                highContrast = effectiveHighContrast,
            )
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = modifier.pipBoyTacticalPanelFrame(
                    enabled = true,
                    color = bracketColor,
                ),
                shape = look.cardShape,
                containerColor = look.cardSurface,
                contentColor = look.cardContentColor,
                border = look.cardBorder,
                useDefaultBorder = false,
                shadowElevation = look.cardElevation,
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                    content = formContent,
                )
            }
        }

        CardStyle.QUIET -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = modifier,
                shape = look.cardShape,
                containerColor = look.cardSurface,
                contentColor = look.cardContentColor,
                border = null,
                useDefaultBorder = true,
                shadowElevation = look.cardElevation,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 0.dp,
                            top = look.densityTokens.microSpacing,
                            end = 0.dp,
                            bottom = look.densityTokens.cardContentPadding.calculateBottomPadding(),
                        ),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
                    content = formContent,
                )
            }
        }

        CardStyle.BOX, CardStyle.CAP, CardStyle.TONAL, CardStyle.CHAMFER -> {
            val retroBevel = look.retroControlBevel
            val decoratedMod = when {
                retroBevel.enabled -> modifier.bevel3DFrame(
                    raised = retroBevel.raisedPolarity,
                    thickness = retroBevel.thickness,
                    doubleBevel = retroBevel.doubleBevel,
                )

                layout.navChrome == NavChrome.STARGATE_COMMAND -> {
                    val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
                    val tactical = stargateTacticalColors(
                        colorScheme = cs,
                        accentColor = cs.primary,
                        surfaceBackground = look.cardSurface,
                        highContrast = effectiveHighContrast,
                    )
                    modifier.stargateTacticalFrame(
                        borderColor = tactical.border,
                        chevronColor = tactical.chevronActive,
                        chamferSize = resolveLoginCardShellChamferSize(layout),
                        sideChevronColor = tactical.chevronSide,
                        highContrast = effectiveHighContrast,
                    )
                }

                layout.navChrome == NavChrome.CYBERPUNK -> {
                    modifier.cyberpunkTacticalFrameForSurface(
                        accentColor = cs.primary,
                        containerColor = look.cardSurface,
                        colorScheme = cs,
                        cutSize = resolveLoginCardShellChamferSize(layout),
                        highContrast = look.highContrast,
                    )
                }

                else -> modifier
            }
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = decoratedMod,
                shape = look.cardShape,
                containerColor = look.cardSurface,
                contentColor = look.cardContentColor,
                border = if (retroBevel.enabled) null else resolveLoginCardShellBorder(layout, look),
                useDefaultBorder = false,
                allowBorderlessInBrutalist = false,
                shadowElevation = look.cardElevation,
                applySurfaceTreatment = !retroBevel.enabled,
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                    content = formContent,
                )
            }
        }
    }
}

fun resolveLoginCardShellChamferSize(
    layout: app.linkpoint.viewer.theme.LayoutPack,
): Dp = resolveChamferCutSize(layout, ChamferSurfaceRole.CARD)

fun resolveLoginCardShellBorder(
    layout: app.linkpoint.viewer.theme.LayoutPack,
    look: app.linkpoint.viewer.theme.ResolvedLook,
): androidx.compose.foundation.BorderStroke? = when (layout.navChrome) {
    NavChrome.WINAMP_CLASSIC,
    NavChrome.WIN95_CLASSIC,
    NavChrome.STARGATE_COMMAND,
    -> null

    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.TOP_PIVOT,
    NavChrome.LEFT_RAIL,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.ORBITAL_HUD,
    NavChrome.COMPACT_DOCK,
    NavChrome.PIP_BOY,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.FRUTIGER_AERO,
    NavChrome.PSP_XMB,
    NavChrome.MAC_AQUA,
    NavChrome.SWISS_GRID,
    NavChrome.BRUTALIST,
    NavChrome.SKEUOMORPH,
    NavChrome.CYBERPUNK,
    -> look.cardBorder
}

data class PipBoyLoginHeaderColors(
    val bannerColor: Color,
    val crtBadgeColor: Color,
)

fun resolvePipBoyLoginHeaderColors(
    colorScheme: ColorScheme,
    cardSurface: Color,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
): PipBoyLoginHeaderColors {
    val opaqueCardSurface = cardSurface.copy(alpha = 1f)
    return PipBoyLoginHeaderColors(
        bannerColor = ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = opaqueCardSurface,
            minRatio = textFloor,
        ),
        crtBadgeColor = ColorContrast.ensureMinContrast(
            fg = colorScheme.secondary,
            bg = opaqueCardSurface,
            minRatio = textFloor,
        ),
    )
}

data class WinampLoginHeaderColors(
    val deckTitleColor: Color,
    val bitrateColor: Color,
)

fun resolveWinampLoginHeaderColors(
    colorScheme: ColorScheme,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
): WinampLoginHeaderColors = WinampLoginHeaderColors(
    deckTitleColor = ColorContrast.ensureMinContrast(
        colorScheme.primary,
        colorScheme.surfaceContainerHighest,
        textFloor,
    ),
    bitrateColor = ColorContrast.ensureMinContrast(
        colorScheme.secondary,
        colorScheme.surfaceContainerHighest,
        textFloor,
    ),
)

fun resolveAeroLoginHeaderLabelColor(
    colorScheme: ColorScheme,
    surfaceTreatment: SurfaceTreatment = SurfaceTreatment.GLOSS,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = if (surfaceTreatment == SurfaceTreatment.GLOSS) {
    ColorContrast.bestOnGlossedColor(
        base = colorScheme.primaryContainer,
        highlight = ColorContrast.specularHighlightFor(colorScheme),
        preferred = colorScheme.onPrimaryContainer,
        minRatio = minRatio,
    )
} else {
    ColorContrast.bestOnColor(
        container = colorScheme.primaryContainer,
        preferred = colorScheme.onPrimaryContainer,
        minRatio = minRatio,
    )
}
