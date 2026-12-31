package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun HudAdjustModeBanner(
    activeHudLabel: String,
    hudScalePercent: Int,
    onReset: () -> Unit,
    onDone: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bannerContainerColor = cs.surfaceContainer.copy(alpha = look.hudBannerSurfaceAlpha)
    val densityTokens = look.densityTokens
    ThemedViewportOverlay(
        containerColor = bannerContainerColor,
        contentColor = cs.onSurface,
        borderColor = cs.hudOverlayBorderColor(
            look = look,
            minAlpha = look.hudBannerBorderAlpha,
            surfaceBackground = bannerContainerColor,
        ),
        modifier = Modifier
            .widthIn(max = 368.dp)
            .linkpointPoliteStatus("Adjusting $activeHudLabel. Drag to move or pinch to scale.")
            .testTag("world_hud_adjust_bar"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.compactSpacing,
            ),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(innerCs.primary, look.hudStatusIndicatorShape),
                )
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_world_adjusting, activeHudLabel),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val scaleBadgeColors = innerCs.opaqueContainerColors(ContainerTone.PRIMARY)
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = scaleBadgeColors.container,
                    contentColor = scaleBadgeColors.content,
                    modifier = Modifier.testTag("world_hud_scale_badge"),
                ) {
                    Text(
                        text = "$hudScalePercent%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding, vertical = 2.dp),
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            ) {
                ThemedButton(
                    onClick = onReset,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_hud_adjust_reset"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_reset", "Reset")), color = innerCs.onSurfaceVariant)
                }
                ThemedButton(
                    onClick = onDone,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = innerCs.primaryContainer,
                        contentColor = innerCs.onPrimaryContainer,
                    ),
                    contentPadding = LocalLinkpointDensity.current.rowContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_hud_adjust_done"),
                    variant = ThemedButtonVariant.TONAL,
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("world_world_ao_done", "Done")), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun DiagnosticPickModeBanner(
    onInspectReticle: () -> Unit,
    onCancel: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bannerColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = LocalLinkpointLook.current.cardShape,
        containerColor = bannerColors.container,
        contentColor = bannerColors.content,
        border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            null
        } else {
            look.borderStroke(
                color = cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.tertiary,
                    minAlpha = 1f,
                    surfaceBackground = bannerColors.container,
                ),
                width = look.hudOverlayBorderWidth,
            )
        },
        modifier = Modifier
            .linkpointPoliteStatus("Tap any 3D object or attachment to inspect")
            .testTag("world_diagnostic_pick_banner"),
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.compactSpacing,
            ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(LinkpointIcons.Action.TouchInteract, contentDescription = null)
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_world_tap_any_3d_object_or),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            ) {
                ThemedButton(
                    onClick = onInspectReticle,
                    variant = ThemedButtonVariant.TONAL,
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.screenPadding,
                        vertical = LocalLinkpointDensity.current.compactSpacing,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_diagnostic_pick_reticle"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_diagnostic_inspect_reticle))
                }
                ThemedButton(
                    onClick = onCancel,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_diagnostic_pick_cancel"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_world_ao_cancel))
                }
            }
        }
    }
}

@Composable
fun RenderFallbackModeBanner(
    fallbackMessage: String,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val windowClass = currentLinkpointWindowClass()
    val compactBanner = shouldUseCompactWorldBanner(
        windowClass = windowClass,
        effectiveFontScale = currentEffectiveFontScale(),
        shortViewportMaxHeight = HUD_SHORT_VIEWPORT_MAX_HEIGHT,
    )
    val bannerColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
    val dismissButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onDismiss,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("render_fallback_dismiss_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = stringResource(FeatureWorldToolsR.string.render_fallback_dismiss_cd),
            )
        }
    }
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = LocalLinkpointLook.current.cardShape,
        containerColor = bannerColors.container,
        contentColor = bannerColors.content,
        borderColor = cs.hudOverlayBorderColor(
            look = look,
            baseColor = cs.tertiary,
            surfaceBackground = bannerColors.container,
        ),
        modifier = Modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("render_fallback_banner"),
    ) {
        val overlayContentColor = LocalContentColor.current
        Column(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = if (compactBanner) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.menuItemVerticalPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(
                if (compactBanner) {
                    LocalLinkpointDensity.current.microSpacing
                } else {
                    LocalLinkpointLook.current.densityTokens.listSpacing
                },
            ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = if (compactBanner) Alignment.CenterVertically else Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Info,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing / 2),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.render_fallback_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!compactBanner) {
                        Text(
                            text = fallbackMessage,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (compactBanner) {
                    ThemedIconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("render_fallback_settings_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.Settings,
                            contentDescription = stringResource(FeatureWorldToolsR.string.render_fallback_settings_action),
                        )
                    }
                    dismissButton()
                }
            }
            if (!compactBanner) {
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                ) {
                    ThemedButton(
                        onClick = onOpenSettings,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("render_fallback_settings_button"),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.render_fallback_settings_action),
                            color = overlayContentColor,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    dismissButton()
                }
            }
        }
    }
}
