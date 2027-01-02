package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.CrossGridHopStopPrompt
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Formats a remaining duration in milliseconds into a compact countdown string (e.g. `14h 20m` or `2d 3h`). */
fun formatHuntCountdown(remainingMs: Long): String {
    val totalMinutes = (remainingMs.coerceAtLeast(0L) / 60_000L)
    if (totalMinutes < 1L) return "<1m"
    val days = totalMinutes / (24L * 60L)
    val hours = (totalMinutes % (24L * 60L)) / 60L
    val minutes = totalMinutes % 60L
    return when {
        days > 0L -> if (hours > 0L) "${days}d ${hours}h" else "${days}d"
        hours > 0L -> if (minutes > 0L) "${hours}h ${minutes}m" else "${hours}h"
        else -> "${minutes}m"
    }
}

/**
 * Collapsible floating HUD pill rendered inside `WorldScreen`'s Top-Center banner slot when a
 * multi-stop hop itinerary is active.
 *
 * Designed to stay compact on small screens, avoid blocking bottom movement controls, enforce
 * minimum 48 dp touch targets on all interactive actions, and respect reduced-motion preferences.
 */
@Composable
fun HopItineraryHudPill(
    itinerary: HopItinerary,
    paused: Boolean,
    collapsed: Boolean,
    onToggleCollapsed: () -> Unit,
    onNextStop: () -> Unit,
    onSkipStop: () -> Unit,
    onTogglePause: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 440.dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    reducedMotionOverride: Boolean? = null,
    displayStopOverride: HopItineraryStop? = null,
    nowMs: Long = System.currentTimeMillis(),
    onHuntPrim: ((HopItineraryStop) -> Unit)? = null,
    onTogglePrizeClaimed: ((HopItineraryStop) -> Unit)? = null,
) {
    val scaleTokens = computeSecondaryHudOverlayScaleTokens(
        scale = scale,
        baseIconSize = 16.dp,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val clampedScale = scaleTokens.clampedScale
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val motion = rememberEffectiveLinkpointMotion(reducedMotionOverride = reducedMotionOverride == true)
    val nextStop = itinerary.nextActionableStop()
    val activeStop = displayStopOverride ?: nextStop
    val isDeferredRetry = activeStop?.status == HopStopStatus.DEFERRED
    val isHuntMode = itinerary.isHunt || activeStop?.hasHuntHint == true
    val progressLabel = "${itinerary.visitedCount}/${itinerary.stops.size}"
    val activeEventEndsAtMs = activeStop?.eventEndsAtMs ?: itinerary.eventEndsAtMs
    val countdownText = activeEventEndsAtMs?.let { endsAt ->
        val remaining = endsAt - nowMs
        if (remaining > 0L) {
            stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_ends_in, formatHuntCountdown(remaining))
        } else {
            stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_event_ended)
        }
    }
    val buttonMinSize = scaleTokens.touchTargetMinSize
    val iconSize = scaleTokens.iconSize
    val collapseIconSize = scaleTokens.scaledIconSize(24.dp)
    val labelMediumStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelMedium)
    val labelSmallStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelSmall)
    val bodySmallStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.bodySmall)
    val densityTokens = look.densityTokens
    val scaledSpacing = densityTokens.listSpacing * clampedScale
    val scaledHorizontalPadding = LocalLinkpointDensity.current.listSpacing * clampedScale

    val stopHeadline = when {
        activeStop != null && isDeferredRetry -> stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_retry_deferred, activeStop.title)
        activeStop != null -> activeStop.title
        itinerary.isCompleted -> stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_completed)
        else -> stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_empty)
    }

    val pillContainerColor = cs.hudOverlaySurface(look)
    val effectiveMaxWidth = computeHopItineraryPillMaxWidth(
        maxWidth = maxWidth,
        scale = clampedScale,
    )
    ThemedSurface(
        modifier = modifier
            .widthIn(max = effectiveMaxWidth)
            .fillMaxWidth()
            .testTag("hop_itinerary_hud_pill"),
        role = ThemedSurfaceRole.PANEL,
        shape = look.panelShape,
        containerColor = pillContainerColor,
        contentColor = cs.onSurface,
        border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            null
        } else {
            look.borderStroke(
                color = cs.hudOverlayBorderColor(
                    look = look,
                    baseColor = cs.primary,
                    surfaceBackground = pillContainerColor,
                ),
                width = look.controlBorderWidth,
            )
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = scaledHorizontalPadding, vertical = LocalLinkpointDensity.current.compactSpacing * clampedScale),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(scaledSpacing),
            ) {
                ThemedIconButton(
                    onClick = onToggleCollapsed,
                    stateDescription = stringResource(
                        if (collapsed) ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed") else ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded"),
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                        .testTag("hop_hud_collapse_toggle"),
                ) {
                    Icon(
                        imageVector = if (collapsed) LinkpointIcons.Nav.ExpandMore else LinkpointIcons.Nav.ExpandLess,
                        contentDescription = stringResource(
                            if (collapsed) FeatureWorldToolsR.string.hop_itinerary_hud_expand_cd else FeatureWorldToolsR.string.hop_itinerary_hud_collapse_cd,
                        ),
                        tint = contentCs.primary,
                        modifier = Modifier
                            .size(collapseIconSize)
                            .testTag("hop_hud_collapse_icon"),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = progressLabel,
                            style = labelMediumStyle,
                            fontWeight = FontWeight.Bold,
                            color = contentCs.primary,
                            modifier = Modifier.testTag("hop_hud_progress_count"),
                        )
                        Text(
                            text = itinerary.name,
                            style = labelSmallStyle,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (countdownText != null) {
                            Text(
                                text = countdownText,
                                style = labelSmallStyle,
                                fontWeight = FontWeight.SemiBold,
                                color = contentCs.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("hop_hud_event_countdown"),
                            )
                        }
                        if (paused) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_paused_badge),
                                style = labelSmallStyle,
                                fontWeight = FontWeight.SemiBold,
                                color = contentCs.tertiary,
                                modifier = Modifier.testTag("hop_hud_paused_badge"),
                            )
                        }
                    }
                    Text(
                        text = stopHeadline,
                        style = bodySmallStyle,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("hop_hud_current_stop"),
                    )
                    if (activeStop != null && activeStop.regionName.isNotBlank() && !activeStop.regionName.equals(activeStop.title, ignoreCase = true)) {
                        Text(
                            text = activeStop.regionName,
                            style = labelSmallStyle,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("hop_hud_region_subtitle"),
                        )
                    }
                }

                ThemedButton(
                    onClick = onNextStop,
                    enabled = nextStop != null,
                    contentPadding = PaddingValues(horizontal = scaledHorizontalPadding, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                        .testTag("hop_hud_next_stop"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.Compass,
                        contentDescription = null,
                        modifier = Modifier.size(iconSize),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing * clampedScale))
                    Text(
                        text = stringResource(
                            if (isDeferredRetry) {
                                FeatureWorldToolsR.string.hop_itinerary_hud_retry_action
                            } else {
                                FeatureWorldToolsR.string.hop_itinerary_hud_next_stop
                            },
                        ),
                        style = labelMediumStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            AnimatedVisibility(
                visible = !collapsed,
                enter = motion.expandEnterTransition(),
                exit = motion.shrinkExitTransition(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val clue = activeStop?.clueText?.trim()?.takeIf { it.isNotEmpty() }
                    if (clue != null) {
                        Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing * clampedScale))
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = contentCs.surfaceContainerLow,
                            contentColor = contentCs.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) {}
                                .testTag("hop_hud_clue_box"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = scaledHorizontalPadding,
                                        vertical = LocalLinkpointDensity.current.compactSpacing * clampedScale,
                                    ),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(scaledSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.World.LightSource,
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                    modifier = Modifier.size(iconSize),
                                )
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_clue_label, clue),
                                    style = bodySmallStyle,
                                    color = contentCs.onSurface,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    if (itinerary.deferredCount > 0) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_deferred_summary, itinerary.deferredCount),
                            style = labelSmallStyle,
                            color = contentCs.secondary,
                            modifier = Modifier
                                .padding(horizontal = LocalLinkpointDensity.current.compactSpacing)
                                .testTag("hop_hud_deferred_summary"),
                        )
                    }
                    Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 6.dp * clampedScale,
                        verticalSpacing = 6.dp * clampedScale,
                    ) {
                        if (isHuntMode && activeStop != null && onHuntPrim != null) {
                            ThemedButton(
                                onClick = { onHuntPrim(activeStop) },
                                variant = ThemedButtonVariant.PRIMARY,
                                contentPadding = PaddingValues(horizontal = scaledHorizontalPadding, vertical = 0.dp),
                                modifier = Modifier
                                    .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                                    .testTag("hop_hud_hunt_prim"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Nav.Radar,
                                    contentDescription = null,
                                    modifier = Modifier.size(iconSize),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing * clampedScale))
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_hunt_prim),
                                    style = labelMediumStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (isHuntMode && activeStop != null && onTogglePrizeClaimed != null) {
                            val claimed = activeStop.prizeClaimed
                            ThemedButton(
                                onClick = { onTogglePrizeClaimed(activeStop) },
                                variant = if (claimed) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                                contentPadding = PaddingValues(horizontal = scaledHorizontalPadding, vertical = 0.dp),
                                modifier = Modifier
                                    .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                                    .testTag("hop_hud_claim_prize"),
                            ) {
                                Icon(
                                    imageVector = if (claimed) LinkpointIcons.Status.CheckCircle else LinkpointIcons.Avatar.Award,
                                    contentDescription = null,
                                    modifier = Modifier.size(iconSize),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing * clampedScale))
                                Text(
                                    text = stringResource(
                                        if (claimed) {
                                            FeatureWorldToolsR.string.hop_itinerary_hud_prize_claimed
                                        } else {
                                            FeatureWorldToolsR.string.hop_itinerary_hud_claim_prize
                                        },
                                    ),
                                    style = labelMediumStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        ThemedButton(
                            onClick = onSkipStop,
                            enabled = nextStop != null && itinerary.pendingCount > 0,
                            variant = ThemedButtonVariant.OUTLINED,
                            contentPadding = PaddingValues(horizontal = scaledHorizontalPadding, vertical = 0.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                                .testTag("hop_hud_skip"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Media.SkipNext,
                                contentDescription = null,
                                modifier = Modifier.size(iconSize),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing * clampedScale))
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.hop_itinerary_hud_skip),
                                style = labelMediumStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ThemedButton(
                            onClick = onTogglePause,
                            variant = ThemedButtonVariant.TONAL,
                            contentPadding = PaddingValues(horizontal = scaledHorizontalPadding, vertical = 0.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                                .testTag("hop_hud_pause"),
                        ) {
                            Icon(
                                imageVector = if (paused) LinkpointIcons.Media.Play else LinkpointIcons.Media.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(iconSize),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing * clampedScale))
                            Text(
                                text = stringResource(
                                    if (paused) FeatureWorldToolsR.string.hop_itinerary_hud_resume else ViewerResourceBridge.stringResByName("hop_itinerary_hud_pause", "Pause"),
                                ),
                                style = labelMediumStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ThemedButton(
                            onClick = onExit,
                            variant = ThemedButtonVariant.TEXT,
                            contentPadding = PaddingValues(horizontal = scaledHorizontalPadding, vertical = 0.dp),
                            modifier = Modifier
                                .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                                .testTag("hop_hud_exit"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = null,
                                modifier = Modifier.size(iconSize),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing * clampedScale))
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("hop_itinerary_hud_exit", "Exit")),
                                style = labelMediumStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Confirmation dialog warning the resident before launching a hop stop scoped to a different grid. */
@Composable
fun CrossGridHopStopConfirmDialog(
    prompt: CrossGridHopStopPrompt,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.hop_itinerary_cross_grid_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("hop_itinerary_cross_grid_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("hop_itinerary_cross_grid_confirm"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.hop_itinerary_cross_grid_confirm))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("hop_itinerary_cross_grid_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.hop_itinerary_cross_grid_body,
                prompt.stop.title,
                prompt.stopGridScope,
                prompt.activeGridScope,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
