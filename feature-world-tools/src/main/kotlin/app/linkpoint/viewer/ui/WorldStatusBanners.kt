package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ParcelObjectHighlightState
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private const val MAX_FOCUS_PILL_NAME_CHARS = 24

@Composable
fun DecoupledCameraResetPill(
    camMode: CameraMode,
    focusTarget: CameraFocusTarget?,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    if (!camMode.isDecoupled) return
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val minHeight = computeScaledTouchTargetDp(scale = clampedScale)
    val rawName = focusTarget?.displayName?.trim()?.takeIf { it.isNotEmpty() }
    val targetName = rawName?.let { name ->
        if (name.length > MAX_FOCUS_PILL_NAME_CHARS) {
            name.take(MAX_FOCUS_PILL_NAME_CHARS - 1).trimEnd() + "…"
        } else {
            name
        }
    }
    val label = when {
        camMode == CameraMode.FREE_PAN -> stringResource(FeatureWorldToolsR.string.world_cam_reset_pill_pan)
        camMode == CameraMode.FLYCAM -> stringResource(ViewerResourceBridge.stringResByName("world_cam_reset_pill_flycam"))
        targetName != null -> stringResource(FeatureWorldToolsR.string.world_cam_reset_pill_following, LocaleFormatters.isolateBidi(targetName))
        else -> stringResource(FeatureWorldToolsR.string.world_cam_reset_pill_orbit)
    }
    val stateDesc = when {
        camMode == CameraMode.FREE_PAN -> stringResource(FeatureWorldToolsR.string.world_cam_state_pan)
        camMode == CameraMode.FLYCAM -> stringResource(ViewerResourceBridge.stringResByName("world_cam_state_flycam"))
        targetName != null -> stringResource(FeatureWorldToolsR.string.world_cam_state_following, LocaleFormatters.isolateBidi(targetName))
        else -> stringResource(FeatureWorldToolsR.string.world_cam_state_orbit)
    }
    val contentDesc = stringResource(FeatureWorldToolsR.string.world_cam_reset_pill_cd, label)
    ThemedHudChip(
        label = label,
        icon = LinkpointIcons.Action.Refresh,
        active = true,
        accent = MaterialTheme.colorScheme.primary,
        contentDescription = contentDesc,
        stateDescription = stateDesc,
        // ui-audio-quiet: camera reset pill delegates audio feedback to caller onReset
        playInteractionSound = false,
        scale = clampedScale,
        onClick = onReset,
        modifier = modifier
            .defaultMinSize(minHeight = minHeight)
            .testTag("world_cam_reset_pill"),
    )
}

@Composable
fun ShowFriendsOnlyHudBanner(
    onShowAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val actionColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
    val bannerSurface = cs.hudOverlaySurface(look)
    ThemedViewportOverlay(
        shape = look.badgeShape,
        containerColor = bannerSurface,
        contentColor = cs.onSurface,
        borderColor = cs.hudOverlayBorderColor(
            look = look,
            minAlpha = look.hudBannerBorderAlpha,
            surfaceBackground = bannerSurface,
        ),
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("world_friends_only_banner"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            modifier = Modifier.padding(
                start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                end = LocalLinkpointDensity.current.rowVerticalPadding,
                top = 2.dp,
                bottom = 2.dp,
            ),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_friends_only_banner_title),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            ThemedClickableSurface(
                onClick = onShowAll,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.buttonShape,
                color = actionColors.container,
                contentColor = actionColors.content,
                borderColor = innerCs.hudOverlayBorderColor(
                    look = look,
                    baseColor = innerCs.primary,
                    surfaceBackground = actionColors.container,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_friends_only_show_all_button"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_friends_only_banner_show_all),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun ParcelObjectHighlightHudBanner(
    highlight: ParcelObjectHighlightState?,
    highlightedCount: Int,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val actionColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
    val bannerSurface = cs.hudOverlaySurface(look)
    val label = highlight?.label?.trim().orEmpty()
    val primCount = highlight?.primCount
    val effectiveObjectCount = maxOf(highlightedCount, highlight?.objectCount ?: 0)
    val summaryText = when {
        label.isNotEmpty() && primCount != null && primCount > 0 -> pluralStringResource(
            ViewerResourceBridge.pluralResByName("world_parcel_highlight_banner_label_prims"),
            primCount,
            LocaleFormatters.isolateBidi(label),
            primCount,
        )

        label.isNotEmpty() && effectiveObjectCount > 0 -> pluralStringResource(
            ViewerResourceBridge.pluralResByName("world_parcel_highlight_banner_label_objects"),
            effectiveObjectCount,
            LocaleFormatters.isolateBidi(label),
            effectiveObjectCount,
        )

        label.isNotEmpty() -> stringResource(
            ViewerResourceBridge.stringResByName("world_parcel_highlight_banner_label_only"),
            LocaleFormatters.isolateBidi(label),
        )

        else -> pluralStringResource(
            ViewerResourceBridge.pluralResByName("world_parcel_highlight_banner_default"),
            effectiveObjectCount,
            effectiveObjectCount,
        )
    }
    val clearCd = stringResource(ViewerResourceBridge.stringResByName("world_parcel_highlight_banner_clear_cd"))
    ThemedViewportOverlay(
        shape = look.badgeShape,
        containerColor = bannerSurface,
        contentColor = cs.onSurface,
        borderColor = cs.hudOverlayBorderColor(
            look = look,
            baseColor = cs.primary,
            minAlpha = look.hudBannerBorderAlpha,
            surfaceBackground = bannerSurface,
        ),
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("world_parcel_highlight_banner"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            modifier = Modifier.padding(
                start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                end = LocalLinkpointDensity.current.rowVerticalPadding,
                top = 2.dp,
                bottom = 2.dp,
            ),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(look.hudStatusIndicatorShape)
                    .background(innerCs.primary),
            )
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            ThemedClickableSurface(
                onClick = onClear,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.buttonShape,
                color = actionColors.container,
                contentColor = actionColors.content,
                borderColor = innerCs.hudOverlayBorderColor(
                    look = look,
                    baseColor = innerCs.primary,
                    surfaceBackground = actionColors.container,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = clearCd }
                    .testTag("world_parcel_highlight_clear_button"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_parcel_highlight_banner_clear")),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun WorldFrozenBanner(
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val resumeColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
    val bannerSurface = cs.hudOverlaySurface(look)
    ThemedViewportOverlay(
        shape = look.badgeShape,
        containerColor = bannerSurface,
        contentColor = cs.onSurface,
        borderColor = cs.hudOverlayBorderColor(
            look = look,
            minAlpha = look.hudBannerBorderAlpha,
            surfaceBackground = bannerSurface,
        ),
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("world_frozen_banner"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            modifier = Modifier.padding(
                start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                end = LocalLinkpointDensity.current.compactSpacing,
                top = 2.dp,
                bottom = 2.dp,
            ),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.ScrollFreeze,
                contentDescription = null,
                tint = innerCs.secondary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_frozen_banner_label),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            val resumeCd = stringResource(FeatureWorldToolsR.string.world_frozen_banner_resume_cd)
            ThemedClickableSurface(
                onClick = onResume,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.buttonShape,
                color = resumeColors.container,
                contentColor = resumeColors.content,
                borderColor = innerCs.hudOverlayBorderColor(
                    look = look,
                    baseColor = innerCs.secondary,
                    surfaceBackground = resumeColors.container,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = resumeCd }
                    .testTag("world_frozen_resume_button"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_frozen_banner_resume),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun WorldCaptureStatusBanner(
    status: String,
    captureInProgress: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val bannerColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = bannerColors.container,
        contentColor = bannerColors.content,
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("world_capture_status"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = status,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(
                        start = LocalLinkpointDensity.current.listSpacing,
                        end = if (captureInProgress) LocalLinkpointDensity.current.listSpacing else 2.dp,
                        top = LocalLinkpointDensity.current.compactSpacing,
                        bottom = LocalLinkpointDensity.current.compactSpacing,
                    ),
            )
            if (!captureInProgress) {
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_capture_status_dismiss_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureWorldToolsR.string.capture_status_dismiss_cd),
                    )
                }
            }
        }
    }
}

@Composable
fun WorldQuickTouchBanner(
    message: String,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val bannerSurface = cs.hudOverlaySurface(look)
    ThemedViewportOverlay(
        containerColor = bannerSurface,
        contentColor = cs.onSurface,
        borderColor = cs.hudOverlayBorderColor(
            look = look,
            minAlpha = look.hudBannerBorderAlpha,
            surfaceBackground = bannerSurface,
        ),
        modifier = modifier.testTag("world_quick_touch_banner"),
    ) {
        Row(
            modifier = Modifier.padding(
                start = LocalLinkpointDensity.current.screenPadding,
                end = LocalLinkpointDensity.current.compactSpacing,
                top = LocalLinkpointDensity.current.microSpacing,
                bottom = LocalLinkpointDensity.current.microSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .linkpointPoliteStatus(),
            )
            ThemedButton(
                onClick = onOpenMenu,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_quick_touch_open_sheet"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_world_menu")))
            }
        }
    }
}
