package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.login.Grid
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.PendingInboundTextShare
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.PendingShortcutAction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.disconnectBannerActions
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.CrtStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalCrtStatus
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LoginHeaderStyle
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.localizedName
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.LcarsElbowHeader
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.PipBoyHeaderTelemetryRule
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedArtDecoRuleHeader
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTerminalBanner
import app.linkpoint.viewer.ui.components.WinampEqVisualizer
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

internal fun pipBoyBannerSpokenLabel(rawBanner: String): String {
    val unbracketed = rawBanner
        .trim()
        .removePrefix("[")
        .removeSuffix("]")
        .trim()
    val segments = unbracketed
        .split("//")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    return if (segments.isNotEmpty()) {
        segments.joinToString(separator = " — ")
    } else {
        rawBanner.trim()
    }
}

@Composable
private fun PipBoyLoginConsoleHeader(
    crtStatus: CrtStatus,
    cs: ColorScheme,
    look: app.linkpoint.viewer.theme.ResolvedLook,
) {
    val bannerText = viewerStringResource("shell_login_linkpoint_os_sign_in", "[ LINKPOINT OS // SIGN IN ]")
    val spokenBannerLabel = pipBoyBannerSpokenLabel(bannerText)
    val headerColors = resolvePipBoyLoginHeaderColors(
        colorScheme = cs,
        cardSurface = look.cardSurface,
        textFloor = look.textFloor,
    )
    val listSpacing = look.densityTokens.listSpacing
    val microSpacing = look.densityTokens.microSpacing
    val crtBadgeText = stringResource(
        when (crtStatus) {
            CrtStatus.ON -> ViewerResourceBridge.stringResByName("shell_login_crt_on", "CRT:ON")

            CrtStatus.OFF -> ViewerResourceBridge.stringResByName("shell_login_crt_off", "CRT:OFF")

            CrtStatus.PAUSED_POWER, CrtStatus.PAUSED_A11Y, CrtStatus.SUPPRESSED_VIEWPORT ->
                ViewerResourceBridge.stringResByName("shell_login_crt_paused", "CRT:PAUSED")
        },
    )
    val crtBadgeDescription = stringResource(
        when (crtStatus) {
            CrtStatus.ON -> ViewerResourceBridge.stringResByName("shell_crt_status_on_cd", "CRT scanlines on")

            CrtStatus.OFF -> ViewerResourceBridge.stringResByName("shell_crt_status_off_cd", "CRT scanlines off")

            CrtStatus.PAUSED_POWER -> ViewerResourceBridge.stringResByName(
                "shell_crt_status_paused_power_cd",
                "CRT scanlines paused by battery or thermal policy",
            )

            CrtStatus.PAUSED_A11Y -> ViewerResourceBridge.stringResByName(
                "shell_crt_status_paused_a11y_cd",
                "CRT scanlines paused by High Contrast or reduced motion",
            )

            CrtStatus.SUPPRESSED_VIEWPORT -> ViewerResourceBridge.stringResByName(
                "shell_crt_status_suppressed_viewport_cd",
                "CRT scanlines off over 3D viewport",
            )
        },
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("login_header_pipboy"),
        verticalArrangement = Arrangement.spacedBy(listSpacing),
    ) {
        PipBoyLoginHeaderRow(
            horizontalGap = listSpacing,
            verticalGap = microSpacing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = bannerText,
                style = MaterialTheme.typography.labelSmall,
                color = headerColors.bannerColor,
                modifier = Modifier.semantics { contentDescription = spokenBannerLabel },
            )
            Text(
                text = crtBadgeText,
                style = MaterialTheme.typography.labelSmall,
                color = headerColors.crtBadgeColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
                modifier = Modifier.semantics { contentDescription = crtBadgeDescription },
            )
        }
        PipBoyHeaderTelemetryRule(
            activeIndex = 0,
            accentColor = cs.primary,
            surfaceBackground = look.cardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .testTag("login_header_pipboy_telemetry_rule"),
        )
    }
}

@Composable
private fun PipBoyLoginHeaderRow(
    horizontalGap: Dp,
    verticalGap: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        content = content,
        modifier = modifier,
    ) { measurables, constraints ->
        require(measurables.size == 2) {
            "PipBoyLoginHeaderRow expects exactly 2 children (banner and CRT badge), got ${measurables.size}"
        }
        val bannerMeasurable = measurables[0]
        val badgeMeasurable = measurables[1]
        val horizontalGapPx = horizontalGap.roundToPx()
        val verticalGapPx = verticalGap.roundToPx()
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val bannerIntrinsicWidth = bannerMeasurable.maxIntrinsicWidth(constraints.maxHeight)
        val badgeIntrinsicWidth = badgeMeasurable.maxIntrinsicWidth(constraints.maxHeight)
        val fitsSingleRow = !constraints.hasBoundedWidth ||
            (bannerIntrinsicWidth + horizontalGapPx + badgeIntrinsicWidth <= constraints.maxWidth)

        if (fitsSingleRow) {
            val badgePlaceable = badgeMeasurable.measure(looseConstraints)
            val bannerMaxWidth = if (constraints.hasBoundedWidth) {
                (constraints.maxWidth - badgePlaceable.width - horizontalGapPx).coerceAtLeast(0)
            } else {
                Constraints.Infinity
            }
            val bannerPlaceable = bannerMeasurable.measure(
                looseConstraints.copy(maxWidth = bannerMaxWidth),
            )
            val layoutWidth = if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                bannerPlaceable.width + horizontalGapPx + badgePlaceable.width
            }.coerceAtLeast(constraints.minWidth)
            val layoutHeight = maxOf(bannerPlaceable.height, badgePlaceable.height)
                .coerceAtLeast(constraints.minHeight)
            layout(layoutWidth, layoutHeight) {
                bannerPlaceable.placeRelative(
                    x = 0,
                    y = (layoutHeight - bannerPlaceable.height) / 2,
                )
                badgePlaceable.placeRelative(
                    x = (layoutWidth - badgePlaceable.width).coerceAtLeast(0),
                    y = (layoutHeight - badgePlaceable.height) / 2,
                )
            }
        } else {
            val bannerPlaceable = bannerMeasurable.measure(looseConstraints)
            val badgePlaceable = badgeMeasurable.measure(looseConstraints)
            val layoutWidth = if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                maxOf(bannerPlaceable.width, badgePlaceable.width)
            }.coerceAtLeast(constraints.minWidth)
            val layoutHeight = (bannerPlaceable.height + verticalGapPx + badgePlaceable.height)
                .coerceAtLeast(constraints.minHeight)
            layout(layoutWidth, layoutHeight) {
                bannerPlaceable.placeRelative(x = 0, y = 0)
                badgePlaceable.placeRelative(
                    x = 0,
                    y = bannerPlaceable.height + verticalGapPx,
                )
            }
        }
    }
}

fun loginHeaderDotShape(
    headerStyle: LoginHeaderStyle,
    badgeShape: Shape,
    statusIndicatorShape: Shape = LookResolver.hudStatusIndicatorShapeFor(LayoutPacks.PSP_XMB),
): Shape = when (headerStyle) {
    LoginHeaderStyle.PSP_XMB_DOT -> statusIndicatorShape
    else -> badgeShape
}

/**
 * Computes a WCAG 2.2 contrast-compliant foreground color (`>= 4.5:1` AA, or `>= 7.0:1` when
 * [highContrast] is true) for the Orbital HUD login beacon against the login card's opaque
 * fallback surface (and against the plain + damped AGSL frosted composite envelope over `#000000`
 * and `#FFFFFF` scenes when [glassEnabled] is true) across all canonical palettes.
 */
fun resolveOrbitalLoginBeaconColor(
    colorScheme: ColorScheme,
    opaqueCardSurface: Color = colorScheme.surfaceContainerLow,
    glassEnabled: Boolean = false,
    highlight: Color? = null,
    isLight: Boolean = ColorContrast.relativeLuminance(colorScheme.surfaceContainerHigh) >= 0.35,
    glassAlpha: Float = 0.84f,
    refractionStrength: Float = 1.0f,
    highContrast: Boolean = false,
): Color {
    val minRatio = ColorContrast.textFloor(highContrast)
    val opaqueBackdrop = opaqueCardSurface.copy(alpha = 1f)
    if (!glassEnabled) {
        return ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = opaqueBackdrop,
            minRatio = minRatio,
        )
    }
    val resolvedHighlight = highlight ?: ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val frostedTint = ColorContrast.resolveLiquidGlassTintForContrast(
        baseTint = colorScheme.surfaceContainerHigh,
        alpha = glassAlpha,
        highlight = resolvedHighlight,
        isLight = isLight,
        highContrast = highContrast,
        refractionStrength = refractionStrength,
    )
    val backgrounds = listOf(opaqueBackdrop) +
        ColorContrast.liquidGlassCompositeEnvelope(
            tint = frostedTint,
            highlight = resolvedHighlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
        )
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = backgrounds,
        minRatio = minRatio,
    )
}

@Composable
fun ColumnScope.LoginBrandHeader(
    brandHeader: String,
) {
    val rawCrtStatus = LocalCrtStatus.current
    val crtEnabled = LocalCrtEffectsEnabled.current
    val crtStatus = if (rawCrtStatus == CrtStatus.ON && !crtEnabled) CrtStatus.OFF else rawCrtStatus
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    when (look.loginHeaderStyle) {
        LoginHeaderStyle.LCARS_ELBOW -> {
            val lcars = look.lcars
            LcarsElbowHeader(
                spineWidth = lcars.compactSpineWidth,
                barHeight = lcars.loginSweepBarHeight,
                outerRadius = lcars.compactElbowOuterRadius,
                innerRadius = lcars.compactElbowInnerRadius,
                gap = lcars.dragHandleGap,
                elbowOverhang = lcars.compactElbowInnerRadius,
                minHeight = lcars.loginHeaderHeight,
                elbowColor = cs.primary,
                sweepPrimaryColor = cs.secondary,
                sweepSecondaryColor = cs.secondary,
                sweepTertiaryColor = cs.tertiary,
                accentBlockWidth = 0.dp,
                endCapWidth = lcars.loginEndCapWidth,
                endCapShape = look.navIndicatorShape,
            )
            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        }

        LoginHeaderStyle.EDITORIAL_RULES -> {
            ThemedHorizontalDivider(
                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                modifier = Modifier.testTag("login_header_editorial"),
            )
            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        }

        LoginHeaderStyle.TERMINAL_BANNER -> {
            ThemedTerminalBanner(
                label = stringResource(FeatureSettingsR.string.shell_login_grid_authentication_terminal),
                modifier = Modifier.testTag("login_header_terminal"),
            )
        }

        LoginHeaderStyle.ORBITAL_BEACON -> {
            val glassEnabled = LocalGlassEffectsEnabled.current
            val lp = LocalLinkpoint.current
            val beaconColor = resolveOrbitalLoginBeaconColor(
                colorScheme = cs,
                opaqueCardSurface = look.cardSurface.copy(alpha = 1f),
                glassEnabled = glassEnabled,
                highlight = lp.specularHighlight,
                isLight = lp.isLight,
                highContrast = look.highContrast,
            )
            Row(
                modifier = Modifier.testTag("login_header_orbital"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(look.badgeShape)
                        .background(beaconColor),
                )
                Text(
                    text = viewerStringResource("shell_login_orbital_cockpit_link", "ORBITAL COCKPIT LINK"),
                    style = MaterialTheme.typography.labelSmall,
                    color = beaconColor,
                    letterSpacing = layout.headerLetterSpacing.sp,
                )
            }
        }

        LoginHeaderStyle.PIP_BOY_CONSOLE -> {
            PipBoyLoginConsoleHeader(
                crtStatus = crtStatus,
                cs = cs,
                look = look,
            )
        }

        LoginHeaderStyle.STARGATE_CHEVRONS -> {
            val stargateColors = stargateTacticalColors(
                colorScheme = cs,
                surfaceBackground = look.cardSurface,
                highContrast = look.highContrast,
            )
            val headerLabel = viewerStringResource("shell_login_sgc_dialing_console_grid_link", "SGC DIALING CONSOLE // GRID LINK")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_stargate"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                StargateChevronStrip(
                    activeSector = StargateChevronSector.GATE_ROOM,
                    destinationLabel = headerLabel,
                    surfaceBackground = look.cardSurface,
                    highContrast = look.highContrast,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                )
                Text(
                    text = headerLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = stargateColors.labelColor,
                )
            }
        }

        LoginHeaderStyle.LIQUID_GLASS_PILL -> {
            val pillColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.badgeShape,
                containerColor = pillColors.container,
                borderColor = look.liquidGlassActivePillBorder,
                modifier = Modifier.testTag("login_header_liquid_glass"),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_login_liquid_glass_grid_access),
                    style = MaterialTheme.typography.labelSmall,
                    color = pillColors.content,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                )
            }
        }

        LoginHeaderStyle.M3_EXPRESSIVE_PILL -> {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.badgeShape,
                containerColor = cs.primaryContainer,
                modifier = Modifier.testTag("login_header_m3_expressive"),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_login_expressive_viewer),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                )
            }
        }

        LoginHeaderStyle.WINAMP_DECK -> {
            val winampHeaderColors = resolveWinampLoginHeaderColors(cs, textFloor = look.textFloor)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_winamp"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surfaceContainerHighest)
                        .bevel3DFrame(sunken = false, doubleBevel = false)
                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                        .testTag("login_header_winamp_titlebar"),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = viewerStringResource("shell_login_winamp_linkpoint_deck", "WINAMP // LINKPOINT DECK"),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Black,
                        color = winampHeaderColors.deckTitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = viewerStringResource("shell_login_128kbps", "128KBPS"),
                        style = MaterialTheme.typography.labelSmall,
                        color = winampHeaderColors.bitrateColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("login_header_winamp_eq_well")
                        .background(cs.background)
                        .bevel3DFrame(sunken = true, doubleBevel = false)
                        .padding(
                            horizontal = LocalLinkpointDensity.current.compactSpacing,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                ) {
                    // Omitted levels is intentional here: offline login header renders a static theme preview.
                    WinampEqVisualizer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp),
                        bars = 14,
                    )
                }
            }
        }

        LoginHeaderStyle.WIN95_TITLEBAR -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.primary)
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("login_header_win95"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_login_linkpoint_95_grid_sign_in),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.onPrimary,
                )
            }
        }

        LoginHeaderStyle.FRUTIGER_AERO_GLOSS -> {
            val badgeRadius = layout.cornerLarge
            val useAeroGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS
            val badgeLabelColor = resolveAeroLoginHeaderLabelColor(
                colorScheme = cs,
                surfaceTreatment = look.surfaceTreatment,
                minRatio = look.textFloor,
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(badgeRadius))
                    .then(
                        if (useAeroGloss) {
                            Modifier.frutigerAeroGloss(cornerRadius = badgeRadius, tint = cs.primaryContainer)
                        } else {
                            Modifier.background(cs.primaryContainer)
                        },
                    )
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("login_header_frutiger_aero"),
            ) {
                Text(
                    text = viewerStringResource("shell_login_aero_glass_grid_access", "Aero Glass · Grid Access"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeLabelColor,
                )
            }
        }

        LoginHeaderStyle.PSP_XMB_DOT -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_psp_xmb"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(
                            loginHeaderDotShape(
                                LoginHeaderStyle.PSP_XMB_DOT,
                                look.badgeShape,
                                look.hudStatusIndicatorShape,
                            ),
                        )
                        .background(cs.primary),
                )
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_login_xmb_cross_media_grid_access),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }

        LoginHeaderStyle.MAC_AQUA_TITLEBAR -> {
            val pinstripeTitleColor = ColorContrast.bestOnMacAquaPinstripeColor(
                base = cs.surfaceContainerHigh,
                stripeColor = cs.onSurface,
                preferred = cs.onSurface,
                alternate = cs.onBackground,
                minRatio = look.textFloor,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_mac_aqua")
                    .macAquaPinstripe()
                    .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                MacAquaTrafficLights()
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_login_linkpoint_aqua_sign_in),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = pinstripeTitleColor,
                )
            }
        }

        LoginHeaderStyle.SWISS_GRID_RULE -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_swiss"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(cs.primary),
                )
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_login_swiss_grid_access),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
                ThemedHorizontalDivider()
            }
        }

        LoginHeaderStyle.BRUTALIST_BLOCK -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = look.headerBackground,
                border = look.borderStroke(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_brutalist"),
            ) {
                Text(
                    text = viewerStringResource("shell_login_brutalist_grid_access", "GRID ACCESS // LINKPOINT"),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = layout.displayFontFamily,
                        letterSpacing = layout.headerLetterSpacing.sp,
                    ),
                    fontWeight = FontWeight.Bold,
                    color = look.headerForeground,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                )
            }
        }

        LoginHeaderStyle.SKEUOMORPH_BEZEL -> {
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = look.tileShape,
                containerColor = look.headerBackground,
                border = look.cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_skeuomorph"),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_login_skeuomorph_grid_access),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = look.headerForeground,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                )
            }
        }

        LoginHeaderStyle.CYBERPUNK_HUD -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = look.headerBackground,
                border = look.borderStroke(cs.primary, width = 1.25.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_cyberpunk"),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_login_cyberpunk_grid_access),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = look.headerForeground,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                )
            }
        }

        LoginHeaderStyle.DOCK_PILL -> {
            val isFrostedGlass = look.surfaceTreatment == SurfaceTreatment.FROSTED &&
                LocalGlassEffectsEnabled.current
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.badgeShape,
                containerColor = look.headerBackground,
                contentColor = if (isFrostedGlass) null else look.headerForeground,
                borderColor = if (isFrostedGlass) null else look.headerDividerColor,
                modifier = Modifier.testTag("login_header_polished"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(look.hudStatusIndicatorShape)
                            .background(contentCs.primary),
                    )
                    Text(
                        text = "${layout.localizedName()} · ${viewerStringResource("shell_login_tab_sign_in", "Sign In")}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalContentColor.current,
                    )
                }
            }
        }

        LoginHeaderStyle.COMPACT_STRIP -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = look.headerBackground,
                borderColor = look.headerDividerColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_compact"),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.listSpacing),
                ) {
                    Text(
                        text = layout.localizedName(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = look.headerForeground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = viewerStringResource("shell_login_tab_sign_in", "Sign In"),
                        style = MaterialTheme.typography.labelSmall,
                        color = frostedCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        LoginHeaderStyle.ART_DECO_RULE -> {
            ThemedArtDecoRuleHeader(
                eyebrow = layout.localizedName().uppercase(),
                subtitle = viewerStringResource("shell_login_tab_sign_in", "Sign In").uppercase(),
                headerLetterSpacing = layout.headerLetterSpacing,
                surfaceBackground = cs.background,
                modifier = Modifier.testTag("login_header_artdeco"),
            )
        }

        LoginHeaderStyle.METRO_PIVOT -> {
            val rawTitle = viewerStringResource("shell_login_tab_sign_in", "Sign In")
            val formattedTitle = rawTitle.lowercase()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("login_header_metro"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(cs.primary),
                )
                Text(
                    text = formattedTitle,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Light,
                        letterSpacing = layout.headerLetterSpacing.sp,
                    ),
                    color = cs.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (formattedTitle != rawTitle) {
                        Modifier.semantics { contentDescription = rawTitle }
                    } else {
                        Modifier
                    },
                )
            }
        }

        LoginHeaderStyle.NONE -> Unit
    }

    LoginBrandLockup(brandHeader = brandHeader)

    Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
}

@Composable
fun ColumnScope.LoginStatusBanners(
    host: ViewerHost,
    grid: Grid,
    name: String,
    password: String,
    passwordOptional: Boolean,
    passwordEditedManually: Boolean,
    rememberMe: Boolean,
    savePassword: Boolean,
    mfa: String,
    effectiveTosAccepted: Boolean,
    working: Boolean,
    pendingInboundUpload: PendingInboundUpload?,
    pendingInboundTextShare: PendingInboundTextShare?,
    pendingShortcutAction: PendingShortcutAction?,
    autoReconnectState: AutoReconnectState,
    disconnectNotice: DisconnectNotice?,
    hasRetainedDisconnectChat: Boolean,
    showDisconnectChatSheet: Boolean,
    onShowDisconnectChatSheetChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val queuedActionLabel: String? = pendingInboundUpload?.let { pendingInboundUploadBannerLabel(it) }
        ?: when (val textShare = pendingInboundTextShare) {
            null -> when (val shortcut = pendingShortcutAction) {
                PendingShortcutAction.TeleportHome ->
                    stringResource(FeatureSettingsR.string.inbound_share_login_ready_home)

                is PendingShortcutAction.TeleportLandmark ->
                    stringResource(FeatureSettingsR.string.inbound_share_login_ready_landmark, shortcut.landmarkName)

                is PendingShortcutAction.TeleportLocation ->
                    stringResource(FeatureSettingsR.string.inbound_share_login_ready_landmark, shortcut.landmarkName)

                is PendingShortcutAction.EquipOutfit ->
                    stringResource(FeatureSettingsR.string.inbound_share_login_ready_outfit, shortcut.outfitName)

                is PendingShortcutAction.OpenFriendIm ->
                    stringResource(FeatureSettingsR.string.inbound_share_login_ready_friend_im, shortcut.friendName)

                is PendingShortcutAction.OpenFriendProfile ->
                    stringResource(FeatureSettingsR.string.inbound_share_login_ready_friend_profile, shortcut.friendName)

                PendingShortcutAction.ToggleVoiceMute ->
                    viewerStringResource("shortcut_mute_voice_long", "Mute Voice")

                PendingShortcutAction.OpenOnlineFriends ->
                    viewerStringResource("shortcut_online_friends_long", "Online Friends")

                is PendingShortcutAction.GetThing ->
                    shortcut.query

                null -> null
            }

            else -> if (textShare.directShareTarget != null) {
                stringResource(FeatureSettingsR.string.inbound_share_login_ready_direct_chat)
            } else {
                stringResource(FeatureSettingsR.string.inbound_share_login_ready_text_choose)
            }
        }
    if (queuedActionLabel != null) {
        ThemedInlineStatusBanner(
            message = queuedActionLabel,
            tone = StatusBadgeTone.PRIMARY,
            icon = when {
                pendingInboundUpload != null -> LinkpointIcons.Inventory.Texture
                pendingInboundTextShare != null -> LinkpointIcons.Comms.ChatThread
                else -> LinkpointIcons.World.Compass
            },
            textStyle = MaterialTheme.typography.labelMedium,
            liveRegionMode = null,
            modifier = Modifier.testTag("login_pending_inbound_banner"),
            trailingAction = {
                ThemedIconButton(
                    onClick = { host.dismissPendingInboundActions() },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("login_pending_inbound_dismiss"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureSettingsR.string.inbound_share_login_dismiss_cd),
                        tint = cs.onSurfaceVariant,
                    )
                }
            },
        )
    }

    if (autoReconnectState.isActive) {
        val reconnectDetail = when (val st = autoReconnectState) {
            is AutoReconnectState.WaitingForNetwork ->
                viewerStringResource("error_recovery_waiting_network", "Waiting for network to reconnect…")

            is AutoReconnectState.Scheduled ->
                viewerStringResource("error_recovery_reconnecting_attempt", "Reconnecting (attempt %1\$d of %2\$d)…", st.attempt, st.maxAttempts)

            is AutoReconnectState.Attempting ->
                viewerStringResource("error_recovery_reconnecting_attempt", "Reconnecting (attempt %1\$d of %2\$d)…", st.attempt, st.maxAttempts)

            else -> stringResource(FeatureSettingsR.string.login_auto_reconnecting_title)
        }
        val reconnectColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = reconnectColors.container,
            contentColor = reconnectColors.content,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("login_auto_reconnect_banner"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointLook.current.densityTokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.login_auto_reconnecting_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.linkpointHeading(),
                )
                app.linkpoint.viewer.ui.components.LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth(),
                    layout = app.linkpoint.viewer.ui.components.LinkpointLoadingLayout.Inline,
                    size = 16.dp,
                    label = reconnectDetail,
                    contentPadding = PaddingValues(),
                    labelColor = cs.onSecondaryContainer,
                    action = {
                        ThemedButton(
                            onClick = { host.cancelLogin() },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("login_auto_reconnect_cancel"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(stringResource(FeatureSettingsR.string.login_auto_reconnecting_cancel))
                        }
                    },
                )
            }
        }
    }

    disconnectNotice?.let { notice ->
        val bannerActions = disconnectBannerActions(notice.kicked, hasRetainedDisconnectChat)
        val canReconnect =
            bannerActions.showReconnect && !working && name.isNotBlank() &&
                (password.isNotEmpty() || passwordOptional) && effectiveTosAccepted
        val noticeRegion = notice.regionName
        val reconnectLabel = if (!noticeRegion.isNullOrBlank()) {
            stringResource(FeatureSettingsR.string.login_reconnect_region, noticeRegion)
        } else {
            stringResource(FeatureSettingsR.string.login_reconnect_generic)
        }
        val disconnectColors = cs.opaqueContainerColors(ContainerTone.ERROR)
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = disconnectColors.container,
            contentColor = disconnectColors.content,
            borderColor = cs.error,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("login_disconnect_banner"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointLook.current.densityTokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(top = LocalLinkpointDensity.current.microSpacing),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Warning,
                            contentDescription = null,
                            tint = disconnectColors.content,
                            modifier = Modifier.size(22.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                            Text(
                                text = stringResource(
                                    if (notice.kicked) {
                                        FeatureSettingsR.string.login_disconnect_kicked_title
                                    } else {
                                        FeatureSettingsR.string.login_disconnect_title
                                    },
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = disconnectColors.content,
                            )
                            Text(
                                text = notice.typedReason.formatLocalized(notice.regionName),
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurface,
                                modifier = Modifier.linkpointAssertiveAlert(),
                            )
                        }
                    }
                    if (bannerActions.showDismiss) {
                        ThemedIconButton(
                            onClick = { host.dismissDisconnectNotice() },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("login_disconnect_dismiss"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = viewerStringResource("login_disconnect_dismiss_cd", "Dismiss alert"),
                                tint = contentCs.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (bannerActions.showReconnect) {
                    ThemedButton(
                        onClick = {
                            host.login(
                                grid,
                                name,
                                password,
                                rememberMe,
                                "last",
                                mfa,
                                savePassword,
                                effectiveTosAccepted,
                                passwordEditedManually = passwordEditedManually,
                            )
                        },
                        enabled = canReconnect,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("login_disconnect_reconnect"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(reconnectLabel)
                    }
                }
                if (bannerActions.showAcknowledge) {
                    ThemedButton(
                        onClick = { host.dismissDisconnectNotice() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("login_disconnect_acknowledge"),
                    ) {
                        Text(viewerStringResource("login_disconnect_acknowledge", "Acknowledge"))
                    }
                }
                if (bannerActions.showViewChat) {
                    ThemedButton(
                        onClick = { onShowDisconnectChatSheetChange(true) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("login_disconnect_view_chat"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Comms.ChatThread,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("login_disconnect_view_chat", "View Chat"))
                    }
                }
            }
        }
        if (showDisconnectChatSheet && hasRetainedDisconnectChat) {
            FeatureSettingsHostBridge.host.PostDisconnectChatSheet(
                host = host,
                notice = notice,
                reconnectLabel = reconnectLabel,
                canReconnect = canReconnect,
                onDismiss = { onShowDisconnectChatSheetChange(false) },
                onReconnect = {
                    host.login(
                        grid,
                        name,
                        password,
                        rememberMe,
                        "last",
                        mfa,
                        savePassword,
                        effectiveTosAccepted,
                        passwordEditedManually = passwordEditedManually,
                    )
                },
            )
        }
    }
}
