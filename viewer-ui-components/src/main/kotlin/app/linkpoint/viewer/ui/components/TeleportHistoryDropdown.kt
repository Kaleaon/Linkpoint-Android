package app.linkpoint.viewer.ui.components

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.adaptiveViewportMaxHeight

fun resolveTeleportHistoryTriggerBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isExpanded: Boolean,
    expandedContainerColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(
        color = if (isExpanded) {
            colorScheme.hudOverlayBorderColor(
                look = look,
                baseColor = colorScheme.primary,
                surfaceBackground = expandedContainerColor,
            )
        } else {
            colorScheme.outlineVariant
        },
    )
}

fun resolveTeleportHistoryPanelBorder(
    look: ResolvedLook,
    outlineColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(color = outlineColor)
}

fun formatRecentTeleportAge(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    context: Context? = null,
): String {
    if (timestampMs <= 0L) return ""
    val deltaMs = (nowMs - timestampMs).coerceAtLeast(0L)
    if (context == null) {
        return LocaleFormatters.formatRelativeAgeSeconds(
            elapsedSeconds = deltaMs / 1_000L,
            monthsTemplate = null,
        )
    }
    val mins = deltaMs / 60_000L
    val hours = mins / 60L
    val days = hours / 24L
    return when {
        mins < 1L -> ViewerResourceBridge.getStringByName(context, "social_recent_time_just_now", "Just now")
        mins < 60L -> ViewerResourceBridge.getStringByName(context, "social_recent_time_minutes_ago", "%1\$dm ago", mins)
        hours < 24L -> ViewerResourceBridge.getStringByName(context, "social_recent_time_hours_ago", "%1\$dh ago", hours)
        else -> ViewerResourceBridge.getStringByName(context, "social_recent_time_days_ago", "%1\$dd ago", days)
    }
}

/**
 * Searchable dropdown history of recent teleport locations, styled natively with
 * [MaterialTheme.colorScheme] for both the World Tools drawer and the cross-region teleport banner.
 */
@Composable
fun SearchableTeleportHistoryDropdown(
    entries: List<TeleportHistoryEntry>,
    onSelectEntry: (TeleportHistoryEntry) -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    showTrigger: Boolean = true,
    onClearHistory: (() -> Unit)? = null,
    triggerTag: String = "teleport_history_dropdown_trigger",
    panelTag: String = "teleport_history_dropdown_panel",
    searchTag: String = "teleport_history_search_input",
    itemTagPrefix: String = "teleport_history_item",
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo> = emptyMap(),
    mapBlocksFetchedAtMs: Long = 0L,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val reducedMotion = rememberReducedMotionEnabled()
    val themeMotion = LocalLinkpointMotion.current
    val effectiveMotion = if (reducedMotion && !themeMotion.isMotionCollapsed) {
        themeMotion.collapsed()
    } else {
        themeMotion
    }
    var internalExpanded by rememberSaveable { mutableStateOf(false) }
    val isExpanded = expanded ?: internalExpanded
    val setExpanded: (Boolean) -> Unit = { next ->
        if (expanded == null) internalExpanded = next
        onExpandedChange?.invoke(next)
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    val filteredEntries = remember(entries, searchQuery) {
        TeleportHistoryFilter.filter(entries, searchQuery)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        if (showTrigger) {
            val chevronRotation by animateFloatAsState(
                targetValue = if (isExpanded) 180f else 0f,
                animationSpec = if (effectiveMotion.isMotionCollapsed) snap() else effectiveMotion.toggleSlideSpec(),
                label = "teleportHistoryChevron",
            )
            val expandedColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
            val collapsedSurfaceColor = cs.hudOverlaySurface(look)
            ThemedClickableSurface(
                onClick = { setExpanded(!isExpanded) },
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.cardShape,
                color = if (isExpanded) expandedColors.container else collapsedSurfaceColor,
                contentColor = if (isExpanded) expandedColors.content else cs.onSurface,
                border = resolveTeleportHistoryTriggerBorder(
                    look = look,
                    colorScheme = cs,
                    isExpanded = isExpanded,
                    expandedContainerColor = expandedColors.container,
                ),
                modifier = run {
                    val triggerCd = if (isExpanded) {
                        viewerStringResource("world_teleport_history_collapse_cd", "Collapse recent teleport locations dropdown")
                    } else {
                        viewerPluralStringResource(
                            "world_teleport_history_open_cd",
                            "Open recent teleport locations dropdown (%1\$d saved)",
                            "Open recent teleport locations dropdown (%1\$d saved)",
                            entries.size,
                            entries.size,
                        )
                    }
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .minimumInteractiveComponentSize()
                        .semantics {
                            contentDescription = triggerCd
                        }
                        .testTag(triggerTag)
                },
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.History,
                        contentDescription = null,
                        tint = if (isExpanded) expandedColors.content else contentCs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = viewerStringResource("shell_teleport_history_dropd_recent_teleports", "Recent Teleports"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (entries.isEmpty()) {
                                viewerStringResource("world_teleport_history_empty", "No locations visited yet")
                            } else {
                                viewerPluralStringResource(
                                    "world_teleport_history_recent_summary",
                                    "%1\$d recent · %2\$s",
                                    "%1\$d recent · %2\$s",
                                    entries.size,
                                    entries.size,
                                    entries.first().displayLabel,
                                )
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(chevronRotation),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = if (effectiveMotion.isMotionCollapsed) EnterTransition.None else effectiveMotion.expandEnterTransition(),
            exit = if (effectiveMotion.isMotionCollapsed) ExitTransition.None else effectiveMotion.shrinkExitTransition(),
            label = "teleport_history_dropdown_body",
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.surfaceContainerLow,
                contentColor = cs.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(panelTag),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(LocalLinkpointDensity.current.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        ThemedSearchTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .weight(1f)
                                .testTag(searchTag),
                            accessibilityLabel = viewerStringResource("world_teleport_history_search_cd", "Search recent teleport locations"),
                            placeholder = {
                                Text(
                                    text = viewerStringResource("shell_teleport_history_dropd_search_region_or_coords", "Search region or coords…"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    ThemedIconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .minimumInteractiveComponentSize()
                                            .testTag("${searchTag}_clear"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.ClearInput,
                                            contentDescription = viewerStringResource("world_tp_history_clear_search_cd", "Clear teleport search"),
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                        )
                        if (onClearHistory != null && entries.isNotEmpty()) {
                            ThemedIconButton(
                                onClick = onClearHistory,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("teleport_history_clear_all"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.ClearList,
                                    contentDescription = viewerStringResource("world_tp_history_clear_recent_cd", "Clear recent teleport history"),
                                    tint = frostedCs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        if (!showTrigger) {
                            ThemedIconButton(
                                onClick = { setExpanded(false) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("teleport_history_close"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = viewerStringResource("world_tp_history_close_recent_cd", "Close recent teleport history"),
                                    tint = frostedCs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    when {
                        entries.isEmpty() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.cardPadding, horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.World.LocationPlace,
                                    contentDescription = null,
                                    tint = frostedCs.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp),
                                )
                                Text(
                                    text = viewerStringResource("shell_teleport_history_dropd_no_recent_teleport_locations_yet", "No recent teleport locations yet"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = frostedCs.onSurface,
                                )
                                Text(
                                    text = viewerStringResource("shell_teleport_history_dropd_regions_you_teleport_from_or", "Regions you teleport from or arrive in appear here."),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = frostedCs.onSurfaceVariant,
                                )
                            }
                        }

                        filteredEntries.isEmpty() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.rowVerticalPadding, horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.NoResults,
                                    contentDescription = null,
                                    tint = frostedCs.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = viewerStringResource("shell_teleport_history_dropd_no_locations_match", "No locations match \"%1\$s\"", searchQuery),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = frostedCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                ThemedButton(
                                    onClick = { searchQuery = "" },
                                    variant = ThemedButtonVariant.TEXT,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                ) {
                                    Text(viewerStringResource("shell_teleport_history_dropd_show_all", "Show all (%1\$s)", entries.size))
                                }
                            }
                        }

                        else -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .adaptiveViewportMaxHeight(
                                        viewportFraction = 0.35f,
                                        fallbackMaxHeight = 216.dp,
                                    )
                                    .compactChromeAdaptiveVerticalScroll(),
                            ) {
                                filteredEntries.forEachIndexed { idx, entry ->
                                    if (idx > 0) {
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                    }
                                    val ageLabel = formatRecentTeleportAge(entry.timestampMs, context = LocalContext.current)
                                    val rowInteractionSource = remember(entry) { MutableInteractionSource() }
                                    val rowShape = LocalLinkpointLook.current.tileShape
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .linkpointFocusRingIndicator(rowInteractionSource, shape = rowShape)
                                            .themedInteractiveState(
                                                interactionSource = rowInteractionSource,
                                                shape = rowShape,
                                            )
                                            .audioClickable(
                                                interactionSource = rowInteractionSource,
                                                indication = LocalIndication.current,
                                                role = Role.Button,
                                            ) {
                                                searchQuery = ""
                                                setExpanded(false)
                                                onSelectEntry(entry)
                                            }
                                            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                                            .testTag("${itemTagPrefix}_$idx"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.World.LocationPlace,
                                            contentDescription = null,
                                            tint = frostedCs.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.regionName,
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = frostedCs.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = if (ageLabel.isNotEmpty()) {
                                                    "${entry.coordinatesLabel} · $ageLabel"
                                                } else {
                                                    entry.coordinatesLabel
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = frostedCs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        RegionHealthBadge(
                                            block = mapBlocks[entry.gridX to entry.gridY],
                                            fetchedAtMs = mapBlocksFetchedAtMs,
                                            testTag = "teleport_region_health_badge",
                                        )
                                        Icon(
                                            imageVector = LinkpointIcons.World.TxOutgoing,
                                            contentDescription = viewerStringResource("world_tp_history_teleport_to_cd", "Teleport to %1\$s", entry.displayLabel),
                                            tint = frostedCs.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
