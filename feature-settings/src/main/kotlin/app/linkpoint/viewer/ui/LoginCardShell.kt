package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LoginHeaderStyle
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveChamferCutSize
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceCornerGeometry
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.components.viewerStringResource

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
            viewerStringResource("shell_login_handoff_banner_local", "Handoff ready — signing in will ask your other device on this Wi-Fi network to log out cleanly first.")

        !active.regionName.isNullOrBlank() ->
            viewerStringResource("shell_login_handoff_banner_region", "Continuing handoff to %1\$s (%2\$s tab).", active.regionName.orEmpty(), active.tab)

        else ->
            viewerStringResource("shell_login_handoff_banner_tab", "Continuing handoff (%1\$s tab).", active.tab)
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
        val cardModifier = if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
            val porcelainCornerGeometry = resolveThemedSurfaceCornerGeometry(
                shape = look.cardShape,
                role = ThemedSurfaceRole.CARD,
                layout = layout,
            )
            modifier.macAquaPorcelainSurface(
                cornerRadius = porcelainCornerGeometry.effectiveCornerRadius,
                bottomCornerRadius = porcelainCornerGeometry.effectiveBottomCornerRadius,
                cornerRadii = porcelainCornerGeometry.asymmetricCornerRadii,
            )
        } else {
            modifier
        }
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = cardModifier,
            shape = look.cardShape,
            containerColor = look.cardSurface.copy(alpha = 1f),
            contentColor = look.cardContentColor,
            border = look.cardBorder,
            useDefaultBorder = false,
            shadowElevation = look.cardElevation,
            applySurfaceTreatment = false,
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
            Column(modifier = modifier) {
                if (look.loginHeaderStyle != LoginHeaderStyle.ART_DECO_RULE &&
                    look.loginHeaderStyle != LoginHeaderStyle.SWISS_GRID_RULE
                ) {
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
                            horizontal = 2.dp,
                            vertical = look.densityTokens.cardContentPadding.calculateTopPadding(),
                        ),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
                    content = formContent,
                )
            }
        }

        CardStyle.FROSTED, CardStyle.SOFT -> {
            val cardMod = if (glassEnabled) {
                modifier.themedLiquidGlass(
                    cornerRadius = layout.cornerMedium,
                    alpha = 0.84f,
                    refractionStrength = 1.0f,
                )
            } else {
                modifier
            }
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = cardMod,
                shape = look.cardShape,
                containerColor = if (glassEnabled) Color.Transparent else look.cardSurface.copy(alpha = 1f),
                contentColor = look.cardContentColor,
                border = if (glassEnabled) null else look.cardBorder,
                useDefaultBorder = false,
                tonalElevation = if (glassEnabled) 0.dp else null,
                shadowElevation = if (glassEnabled) 0.dp else look.cardElevation,
                applySurfaceTreatment = false,
            ) {
                FrostedBackdropScope(
                    active = glassEnabled,
                    containerTint = cs.surfaceContainerHigh,
                    rawContentColor = look.cardContentColor,
                    glassAlpha = 0.84f,
                    refractionStrength = 1.0f,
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
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = modifier,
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
                    val tactical = stargateTacticalColors(
                        colorScheme = cs,
                        accentColor = cs.primary,
                        surfaceBackground = look.cardSurface,
                    )
                    modifier.stargateTacticalFrame(
                        borderColor = tactical.border,
                        chevronColor = tactical.chevronActive,
                        chamferSize = resolveLoginCardShellChamferSize(layout),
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

data class WinampLoginHeaderColors(
    val deckTitleColor: Color,
    val bitrateColor: Color,
)

fun resolveWinampLoginHeaderColors(colorScheme: ColorScheme): WinampLoginHeaderColors = WinampLoginHeaderColors(
    deckTitleColor = ColorContrast.ensureMinContrast(
        colorScheme.primary,
        colorScheme.surfaceContainerHighest,
        ColorContrast.WCAG_AA_TEXT,
    ),
    bitrateColor = ColorContrast.ensureMinContrast(
        colorScheme.secondary,
        colorScheme.surfaceContainerHighest,
        ColorContrast.WCAG_AA_TEXT,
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
