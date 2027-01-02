package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveChamferCutSize
import app.linkpoint.viewer.theme.resolveFrostedPrimaryInk
import app.linkpoint.viewer.ui.components.GlossedBackdropScope
import app.linkpoint.viewer.ui.components.LocalThemedSurfaceBackdropColor
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedFrostedGlassHost
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrame
import app.linkpoint.viewer.ui.components.drawBottomHairlineRule
import app.linkpoint.viewer.ui.components.drawStartAccentBar
import app.linkpoint.viewer.ui.components.drawTopHairlineRule
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.rememberSkeuomorphBevelRaised
import app.linkpoint.viewer.ui.components.resolveThemedCardAccentBarDrawColor
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun ReportAbuseMoreRoute(host: ViewerHost) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ResponsiveScreenContainer(
        contentModifier = Modifier.testTag("report_abuse_screen_content"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .shellOverlayBottomPadding(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.report_abuse_subtitle),
                style = MaterialTheme.typography.bodyMedium,
            )
            ThemedButton(
                onClick = { host.openAbuseReport() },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("more_open_report_abuse_btn"),
            ) {
                Icon(LinkpointIcons.Status.ReportAbuse, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(UiComponentsR.string.report_abuse_title))
            }
        }
    }
}

@Composable
internal fun DiagnosticsScreen(host: ViewerHost) {
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeGridProfile = subViewSelections[ScreenSubViewRegistry.SCREEN_DIAGNOSTICS] ?: "agni"
    DiagnosticsAndBugReportsContent(host = host, gridProfileFilter = activeGridProfile)
}

/**
 * Standalone Cache & Storage management screen mapped to canonical route `CACHE`
 * (`ScreenSubViewRegistry.SCREEN_CACHE`), reusing [storageAndCacheSettingsItems].
 */
@Composable
fun CacheScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_CACHE] ?: "cache"
    val cacheSectionMode = if (activeSubView == "prefs") {
        CacheSectionMode.PREFS
    } else {
        CacheSectionMode.CACHE
    }
    val listState = rememberLazyListState()
    LaunchedEffect(activeSubView) {
        listState.scrollToItem(0)
    }
    ResponsiveLazyColumn(
        modifier = modifier.fillMaxSize(),
        listModifier = Modifier.testTag("cache_screen"),
        state = listState,
        applyShellOverlayBottomPadding = true,
    ) {
        item(key = "cache_subview_marker") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cache_subview_$activeSubView"),
            ) {
                if (activeSubView == "prefs") {
                    ThemedSectionTitle(stringResource(R.string.more_cache_subtitle))
                } else {
                    ThemedSectionTitle(stringResource(R.string.more_cache_label))
                }
            }
        }
        storageAndCacheSettingsItems(host = host, mode = cacheSectionMode)
    }
}

@Composable
internal fun MoreProfileCard(
    accountLabel: String,
    presenceStatus: PresenceStatus,
    layout: LayoutPack,
    look: ResolvedLook,
    hubChrome: MoreHubChromeConfig,
    glassEnabled: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navChrome = layout.navChrome
    val isMetroProfile = look.previewCardChrome == PreviewCardChrome.METRO_FLAT
    val profileShape = look.cardShape
    val interactionSource = remember { MutableInteractionSource() }
    val metroAccentBarColor = if (isMetroProfile && look.cardAccentBarWidth > 0.dp) {
        resolveThemedCardAccentBarDrawColor(
            accentColor = look.cardAccentBarColor,
            look = look,
            containerColor = hubChrome.profileSurfaceColor,
            colorScheme = cs,
            hostBackdropColor = LocalThemedSurfaceBackdropColor.current,
        )
    } else {
        Color.Transparent
    }
    val metroAccentBarWidth = if (
        isMetroProfile &&
        look.cardAccentBarWidth > 0.dp &&
        metroAccentBarColor != Color.Transparent
    ) {
        look.cardAccentBarWidth
    } else {
        0.dp
    }
    val residentTitle =
        if (navChrome == NavChrome.PIP_BOY) {
            "[ ${accountLabel.uppercase()} ]"
        } else {
            accountLabel
        }
    val profileDecor =
        when (look.previewCardChrome) {
            PreviewCardChrome.LIQUID_GLASS -> Modifier

            PreviewCardChrome.BEVEL_3D -> {
                Modifier.retroBevelChrome(
                    look = look,
                    polarity = rememberRetroBevelPolarity(
                        look = look,
                        interactionSource = interactionSource,
                    ),
                )
            }

            PreviewCardChrome.FRUTIGER_AERO_GLOSS -> {
                if (hubChrome.useAeroProfileGloss) {
                    Modifier
                        .clip(profileShape)
                        .frutigerAeroGloss(
                            cornerRadius = hubChrome.profileGlossCornerRadius,
                            tint = cs.surfaceContainerHigh,
                        )
                } else {
                    Modifier
                }
            }

            PreviewCardChrome.ART_DECO_STEPPED -> {
                Modifier.artDecoSteppedFrame(
                    metallic = LocalLinkpoint.current.metallic,
                    fallbackAccent = cs.primary,
                    surfaceBackground = hubChrome.profileSurfaceColor.takeIf { it.alpha > 0f } ?: cs.background,
                )
            }

            PreviewCardChrome.SKEUOMORPH_TACTILE -> {
                Modifier.roundedTactileBevel(
                    cornerRadius = layout.cornerMedium,
                    raised = rememberSkeuomorphBevelRaised(
                        look = look,
                        interactionSource = interactionSource,
                    ),
                    drawRim = false,
                )
            }

            PreviewCardChrome.STARGATE_COMMAND -> {
                val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = hubChrome.profileSurfaceColor,
                    highContrast = effectiveHighContrast,
                )
                Modifier.stargateTacticalFrame(
                    borderColor = tactical.border,
                    chevronColor = tactical.chevronActive,
                    chamferSize = layout.cornerMedium.coerceAtLeast(6.dp),
                    sideChevronColor = tactical.chevronSide,
                    highContrast = effectiveHighContrast,
                )
            }

            PreviewCardChrome.SWISS_HAIRLINE -> {
                if (hubChrome.profileAndTileBorder == null && hubChrome.topRuleWidth > 0.dp) {
                    Modifier.drawTopHairlineRule(
                        width = hubChrome.topRuleWidth,
                        color = hubChrome.topRuleColor,
                    )
                } else if (hubChrome.profileAndTileBorder == null && hubChrome.bottomRuleWidth > 0.dp) {
                    Modifier.drawBottomHairlineRule(
                        width = hubChrome.bottomRuleWidth,
                        color = hubChrome.bottomRuleColor,
                    )
                } else {
                    Modifier
                }
            }

            PreviewCardChrome.CYBERPUNK_CHAMFER -> {
                val tactical = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = hubChrome.profileSurfaceColor,
                    highContrast = look.highContrast,
                )
                Modifier.cyberpunkTacticalFrame(
                    borderColor = tactical.border,
                    tickColor = tactical.tick,
                    cutSize = resolveMoreProfileCardChamferSize(layout),
                )
            }

            PreviewCardChrome.CRT_TERMINAL -> {
                Modifier.moreHubCornerFrame(
                    look = look,
                    role = MoreHubCornerFrameRole.PROFILE,
                    accentColor = cs.primary,
                    surfaceBackground = hubChrome.profileSurfaceColor,
                    fallbackBackground = cs.background,
                )
            }

            PreviewCardChrome.METRO_FLAT -> {
                if (metroAccentBarWidth > 0.dp) {
                    Modifier.drawStartAccentBar(
                        width = metroAccentBarWidth,
                        color = metroAccentBarColor,
                    )
                } else {
                    Modifier
                }
            }

            PreviewCardChrome.PSP_XMB_FROSTED,
            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            PreviewCardChrome.BRUTALIST_FRAME,
            PreviewCardChrome.LCARS_CAP,
            -> Modifier

            PreviewCardChrome.STANDARD -> {
                if (hubChrome.profileAndTileBorder == null && hubChrome.bottomRuleWidth > 0.dp) {
                    Modifier.drawBottomHairlineRule(
                        width = hubChrome.bottomRuleWidth,
                        color = hubChrome.bottomRuleColor,
                    )
                } else {
                    Modifier
                }
            }
        }
    val profileElevation =
        when (look.previewCardChrome) {
            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            PreviewCardChrome.SKEUOMORPH_TACTILE,
            PreviewCardChrome.STARGATE_COMMAND,
            PreviewCardChrome.CYBERPUNK_CHAMFER,
            -> look.cardElevation

            else -> 0.dp
        }
    val inFrostedBackdropHost = LocalFrostedBackdropHost.current
    val isFrostedProfile = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val useFrostedProfileHost = isFrostedProfile && !inFrostedBackdropHost
    val isAeroGlossHost = look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS &&
        hubChrome.useAeroProfileGloss &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
    val profileFrostedAlpha = if (look.previewCardChrome == PreviewCardChrome.PSP_XMB_FROSTED) {
        ColorContrast.LIQUID_GLASS_CARD_ALPHA
    } else {
        0.80f
    }
    val profileFrostedRefraction = if (look.previewCardChrome == PreviewCardChrome.PSP_XMB_FROSTED) {
        ColorContrast.LIQUID_GLASS_CARD_REFRACTION
    } else {
        0.9f
    }
    val profileFrostedTintOverride = if (look.previewCardChrome == PreviewCardChrome.PSP_XMB_FROSTED) {
        look.cardSurface
    } else {
        null
    }
    val avatarBorder = resolveMoreProfileAvatarBorder(look = look, colorScheme = cs)
    val profileCardBorder = hubChrome.profileAndTileBorder
    val clipBackdropInsideSurface = previewCardAppliesBackdropInsideSurfaceClip(look.previewCardChrome)
    ThemedFrostedGlassHost(
        active = useFrostedProfileHost,
        cornerRadius = layout.cornerMedium,
        glassAlpha = profileFrostedAlpha,
        refractionStrength = profileFrostedRefraction,
        containerTint = profileFrostedTintOverride ?: cs.surfaceContainerHigh,
        tintOverride = profileFrostedTintOverride,
        rawContentColor = look.liquidGlassForeground,
        modifier = Modifier
            .fillMaxWidth()
            .clip(profileShape),
    ) {
        ThemedSurface(
            onClick = onClick,
            shape = profileShape,
            containerColor = hubChrome.profileSurfaceColor,
            contentColor = if (isFrostedProfile) LocalContentColor.current else null,
            border = profileCardBorder,
            useDefaultBorder = false,
            applySurfaceTreatment = look.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            allowNeutralCardFillNormalization = !isMetroProfile,
            tonalElevation = profileElevation,
            shadowElevation = profileElevation,
            interactionSource = interactionSource,
            frameModifier = profileDecor,
            modifier =
            Modifier
                .fillMaxWidth()
                .semantics { role = Role.Button }
                .testTag("more_item_my_profile"),
        ) {
            CompositionLocalProvider(LocalAeroGlossHost provides isAeroGlossHost) {
                GlossedBackdropScope(
                    active = isAeroGlossHost,
                    containerColor = cs.surfaceContainerHigh,
                ) {
                    val profileCs = MaterialTheme.colorScheme
                    val dotColor =
                        when (presenceStatus) {
                            PresenceStatus.ONLINE -> profileCs.primary
                            PresenceStatus.AWAY -> profileCs.tertiary
                            PresenceStatus.BUSY -> profileCs.error
                        }
                    val horizontalPadding = LocalLinkpointDensity.current.menuItemHorizontalPadding
                    val verticalPadding = LocalLinkpointDensity.current.cardPadding
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .moreSurfaceInnerBackdrop(
                                    clipBackdropInsideSurface && look.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE,
                                )
                                .padding(
                                    start = horizontalPadding + metroAccentBarWidth,
                                    top = verticalPadding,
                                    end = horizontalPadding,
                                    bottom = verticalPadding,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            val avatarShape = if (isMetroProfile) RectangleShape else look.avatarClipShape
                            val avatarContainerColor = if (isMetroProfile) profileCs.primary else profileCs.primaryContainer
                            val avatarIconTint = if (isMetroProfile) profileCs.onPrimary else profileCs.onPrimaryContainer
                            Box(
                                modifier =
                                Modifier
                                    .size(44.dp)
                                    .clip(avatarShape)
                                    .then(
                                        if (avatarBorder != null) {
                                            Modifier.themedBorder(border = avatarBorder, shape = avatarShape)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .background(avatarContainerColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.AccountCircle,
                                    contentDescription = null,
                                    tint = avatarIconTint,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                            val profileSecondaryInk = if (isMetroProfile) {
                                resolveMetroTileSubtitleColor(
                                    contentColor = profileCs.onSurface,
                                    backgroundColor = hubChrome.profileSurfaceColor,
                                    minContrast = look.textFloor,
                                )
                            } else {
                                resolveMoreProfileSecondaryInk(
                                    isFrostedProfile = isFrostedProfile,
                                    look = look,
                                    fallback = profileCs.onSurfaceVariant,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                ) {
                                    Text(
                                        text = residentTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (navChrome == NavChrome.PIP_BOY) {
                                            profileCs.primary
                                        } else {
                                            resolveFrostedPrimaryInk(isFrostedProfile, look, profileCs.onSurface)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .then(
                                                if (navChrome == NavChrome.PIP_BOY) {
                                                    Modifier.clearAndSetSemantics {
                                                        text = AnnotatedString(accountLabel)
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                    )
                                    Box(
                                        modifier =
                                        Modifier
                                            .size(8.dp)
                                            .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                            .background(dotColor),
                                    )
                                    Text(
                                        text = presenceStatus.localizedLabel().let { label ->
                                            when {
                                                layout.uppercaseHeaders -> label.uppercase()
                                                isMetroProfile -> label.lowercase()
                                                else -> label
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = profileSecondaryInk,
                                    )
                                }
                                val profileSubtitle = stringResource(R.string.shell_more_my_profile_bio_picks_classifieds)
                                Text(
                                    text = if (isMetroProfile) profileSubtitle.lowercase() else profileSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = profileSecondaryInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = LinkpointIcons.Nav.ChevronRight,
                                contentDescription = null,
                                tint =
                                when {
                                    isMetroProfile && metroAccentBarColor != Color.Transparent -> metroAccentBarColor

                                    navChrome == NavChrome.PIP_BOY ||
                                        navChrome == NavChrome.STARGATE_COMMAND ||
                                        navChrome == NavChrome.CYBERPUNK -> profileCs.primary

                                    else -> profileSecondaryInk
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun resolveMoreProfileCardChamferSize(
    layout: LayoutPack,
): Dp = resolveChamferCutSize(layout, ChamferSurfaceRole.CARD)
