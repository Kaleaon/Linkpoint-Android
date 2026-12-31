package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedExpandableRow
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.flow.distinctUntilChanged

private val OUTLINER_MAX_LIST_HEIGHT = 220.dp
private val OUTLINER_MAX_LIST_HEIGHT_NARROW = 280.dp

@Composable
fun BuildStudioLinksetOutliner(
    outlinerKey: Any,
    parts: List<BuildStudioOutlinerPart>,
    selectedLocalIds: Set<Long>,
    canDelink: Boolean,
    onSelectPart: (BuildStudioOutlinerPart) -> Unit,
    onFocusPart: (BuildStudioOutlinerPart) -> Unit,
    onDelinkPart: (BuildStudioOutlinerPart) -> Unit,
    modifier: Modifier = Modifier,
    showGroupCollapseToggles: Boolean = false,
    onRequestVisiblePartProperties: (suspend (List<LinksetPartInspectorItem>) -> Unit)? = null,
    host: ViewerHost? = null,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    var searchQuery by remember(outlinerKey) { mutableStateOf("") }
    var activeFilter by remember(outlinerKey) { mutableStateOf(BuildStudioOutlinerFilter.ALL) }
    var collapsedGroupRoots by remember(outlinerKey) { mutableStateOf(emptySet<Long>()) }
    var pendingDelinkPart by remember(outlinerKey) { mutableStateOf<BuildStudioOutlinerPart?>(null) }
    val listState = rememberLazyListState()

    val visibleParts = remember(parts, searchQuery, activeFilter, collapsedGroupRoots) {
        filterBuildStudioOutlinerParts(
            parts = parts,
            query = searchQuery,
            filter = activeFilter,
            collapsedGroupRoots = collapsedGroupRoots,
        )
    }

    LaunchedEffect(parts) {
        val pending = pendingDelinkPart
        if (pending != null && parts.none { it.localId == pending.localId && it.isChildInLinkset }) {
            pendingDelinkPart = null
        }
    }

    if (onRequestVisiblePartProperties != null) {
        LaunchedEffect(outlinerKey, listState, visibleParts, onRequestVisiblePartProperties) {
            val byLocalId = visibleParts.associateBy { it.localId }
            snapshotFlow {
                listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long }
            }
                .distinctUntilChanged()
                .collect { visibleIds ->
                    val pendingItems = visibleIds.mapNotNull { id ->
                        val part = byLocalId[id]
                        if (part != null && !part.propertiesLoaded) part.inspectorItem else null
                    }
                    if (pendingItems.isNotEmpty()) {
                        onRequestVisiblePartProperties(pendingItems)
                    }
                }
        }
    }

    val isFiltering = searchQuery.isNotBlank() || activeFilter != BuildStudioOutlinerFilter.ALL

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("build_linkset_outliner"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            accessibilityLabel = viewerPluralStringResource(
                "world_build_studio_outliner_search_placeholder",
                "Filter %1\$d part by name or #",
                "Filter %1\$d parts by name or #",
                parts.size,
                parts.size,
            ),
            placeholder = {
                Text(
                    text = viewerPluralStringResource(
                        "world_build_studio_outliner_search_placeholder",
                        "Filter %1\$d part by name or #",
                        "Filter %1\$d parts by name or #",
                        parts.size,
                        parts.size,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.Search,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    ThemedIconButton(
                        onClick = { searchQuery = "" },
                        modifier = Modifier.testTag("build_linkset_outliner_clear_search"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = viewerStringResource("world_build_studio_outliner_clear_search_cd", "Clear search"),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
                .testTag("build_linkset_outliner_search"),
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("build_linkset_outliner_filters"),
        ) {
            ThemedChip(
                selected = activeFilter == BuildStudioOutlinerFilter.ALL,
                onClick = { activeFilter = BuildStudioOutlinerFilter.ALL },
                label = viewerStringResource("world_area_search_filter_all", "All"),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_linkset_outliner_filter_all"),
            )
            ThemedChip(
                selected = activeFilter == BuildStudioOutlinerFilter.SCRIPTED,
                onClick = { activeFilter = BuildStudioOutlinerFilter.SCRIPTED },
                label = viewerStringResource("world_area_search_scripted", "Scripted"),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_linkset_outliner_filter_scripted"),
            )
            ThemedChip(
                selected = activeFilter == BuildStudioOutlinerFilter.LOCKED,
                onClick = { activeFilter = BuildStudioOutlinerFilter.LOCKED },
                label = viewerStringResource("world_build_studio_flag_locked", "Locked"),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_linkset_outliner_filter_locked"),
            )
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        if (visibleParts.isEmpty()) {
            Text(
                text = viewerStringResource("world_build_studio_outliner_empty_filtered", "No matching parts"),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = densityTokens.listSpacing)
                    .linkpointPoliteStatus()
                    .testTag("build_linkset_outliner_empty"),
            )
        } else {
            val fontScale = currentEffectiveFontScale()
            val baseMaxListHeight = if (currentLinkpointWindowClass().widthDp < 360f) {
                OUTLINER_MAX_LIST_HEIGHT_NARROW
            } else {
                OUTLINER_MAX_LIST_HEIGHT
            }
            val maxListHeight = baseMaxListHeight * fontScale.coerceIn(1f, 2f)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxListHeight)
                    .testTag("build_linkset_outliner_list"),
            ) {
                items(
                    items = visibleParts,
                    key = { it.localId },
                ) { part ->
                    val isSelected = part.localId in selectedLocalIds
                    val isGroupCollapsible = showGroupCollapseToggles &&
                        !isFiltering &&
                        part.isRoot &&
                        part.groupSize >= 2
                    val isGroupCollapsed = part.groupRootLocalId in collapsedGroupRoots
                    BuildStudioLinksetOutlinerRow(
                        part = part,
                        isSelected = isSelected,
                        canDelink = canDelink && part.isChildInLinkset && !part.isLocked,
                        showGroupToggle = isGroupCollapsible,
                        isGroupCollapsed = isGroupCollapsed,
                        onToggleGroup = {
                            collapsedGroupRoots = if (isGroupCollapsed) {
                                collapsedGroupRoots - part.groupRootLocalId
                            } else {
                                collapsedGroupRoots + part.groupRootLocalId
                            }
                        },
                        onSelect = { onSelectPart(part) },
                        onFocus = { onFocusPart(part) },
                        onRequestDelink = { pendingDelinkPart = part },
                    )
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                }
            }
        }
    }

    val delinkTarget = pendingDelinkPart
    if (delinkTarget != null) {
        ConfirmDestructiveDialog(
            title = viewerStringResource("world_build_studio_outliner_delink_confirm_title", "Delink child prim?"),
            message = viewerStringResource("world_build_studio_outliner_delink_confirm_message", "Unlink %1\$s from this linkset?", delinkTarget.name),
            confirmLabel = viewerStringResource("world_build_studio_delink", "Delink"),
            onConfirm = {
                pendingDelinkPart = null
                onDelinkPart(delinkTarget)
            },
            onDismiss = { pendingDelinkPart = null },
            confirmTestTag = "build_linkset_outliner_delink_confirm",
            dismissTestTag = "build_linkset_outliner_delink_cancel",
        )
    }
}

/** Resolved background and text colors for a [BuildStudioLinksetOutlinerRow]. */
data class BuildStudioOutlinerRowColors(
    val background: Color,
    val textColor: Color,
    val indexColor: Color,
)

/**
 * Resolves row background and foreground colors for [BuildStudioLinksetOutlinerRow].
 * In Brutalist mode, selected rows render as a flat opaque fill (`alpha == 1.0f`) with
 * contrast-verified text (>= 4.5:1 AA, >= 7.0:1 AAA high-contrast); non-Brutalist packs keep
 * their subtle translucent selection tint.
 */
fun resolveBuildStudioOutlinerRowColors(
    isSelected: Boolean,
    colorScheme: ColorScheme,
    look: ResolvedLook,
    highContrast: Boolean = look.highContrast,
): BuildStudioOutlinerRowColors {
    if (!isSelected) {
        return BuildStudioOutlinerRowColors(
            background = colorScheme.surfaceContainerLow,
            textColor = colorScheme.onSurface,
            indexColor = colorScheme.onSurfaceVariant,
        )
    }
    val isBrutalist = look.chromeProfile == ChromeProfile.BRUTALIST
    val background = colorScheme.subtleContainerTint(
        tone = ContainerTone.PRIMARY,
        highContrast = highContrast,
        brutalist = isBrutalist,
    )
    val selectedFg = if (isBrutalist) {
        ColorContrast.bestOnColor(
            container = background,
            preferred = colorScheme.onPrimaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.textFloor(highContrast),
        )
    } else {
        colorScheme.primary
    }
    return BuildStudioOutlinerRowColors(
        background = background,
        textColor = selectedFg,
        indexColor = selectedFg,
    )
}

@Composable
private fun BuildStudioLinksetOutlinerRow(
    part: BuildStudioOutlinerPart,
    isSelected: Boolean,
    canDelink: Boolean,
    showGroupToggle: Boolean,
    isGroupCollapsed: Boolean,
    onToggleGroup: () -> Unit,
    onSelect: () -> Unit,
    onFocus: () -> Unit,
    onRequestDelink: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val rowColors = resolveBuildStudioOutlinerRowColors(
        isSelected = isSelected,
        colorScheme = cs,
        look = look,
        highContrast = LocalHighContrastEnabled.current || look.highContrast,
    )
    val rowBg = rowColors.background
    val textColor = rowColors.textColor
    val indexColor = rowColors.indexColor
    val isNarrowViewport = currentLinkpointWindowClass().widthDp < 360f
    val startPadding = if (part.isChildInLinkset) {
        if (isNarrowViewport) {
            densityTokens.listSpacing
        } else {
            densityTokens.sectionSpacing + densityTokens.listSpacing
        }
    } else {
        densityTokens.microSpacing
    }
    val showRootBadge = part.isRoot && part.groupSize >= 2
    val hasBadges = showRootBadge || part.isScripted || part.isLocked
    val fontScale = currentEffectiveFontScale()
    val trailingActions: @Composable () -> Unit = {
        ThemedFlowActionRow(
            horizontalSpacing = densityTokens.microSpacing,
            verticalSpacing = densityTokens.microSpacing,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing, Alignment.End),
            itemVerticalAlignment = Alignment.CenterVertically,
            fillMaxWidth = false,
        ) {
            ThemedIconButton(
                onClick = onFocus,
                activeContainer = isSelected,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("build_linkset_outliner_focus_${part.localId}"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.FocusCamera,
                    contentDescription = viewerStringResource("world_build_studio_outliner_focus_cd", "Focus camera on %1\$s", part.name),
                    tint = if (isSelected) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            if (canDelink) {
                ThemedIconButton(
                    onClick = onRequestDelink,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("build_linkset_outliner_delink_${part.localId}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Unlink,
                        contentDescription = viewerStringResource("world_build_studio_outliner_delink_cd", "Delink %1\$s", part.name),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .background(rowBg)
            .padding(
                start = startPadding,
                end = densityTokens.microSpacing,
                top = densityTokens.microSpacing,
                bottom = densityTokens.microSpacing,
            ),
    ) {
        val stackTrailingActions = shouldStackCompactRosterActions(
            containerWidth = maxWidth,
            canModerate = canDelink || showGroupToggle,
            effectiveFontScale = fontScale,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                if (showGroupToggle) {
                    val toggleCd = stringResource(
                        if (isGroupCollapsed) {
                            ViewerResourceBridge.stringResByName("world_build_studio_outliner_group_expand_cd", "Expand linkset %1\$s")
                        } else {
                            ViewerResourceBridge.stringResByName("world_build_studio_outliner_group_collapse_cd", "Collapse linkset %1\$s")
                        },
                        part.name,
                    )
                    ThemedIconButton(
                        onClick = onToggleGroup,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("build_linkset_outliner_group_toggle_${part.localId}"),
                    ) {
                        Icon(
                            imageVector = if (isGroupCollapsed) {
                                LinkpointIcons.Nav.ChevronRight
                            } else {
                                LinkpointIcons.Nav.ChevronDown
                            },
                            contentDescription = toggleCd,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                val rowInteractionSource = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .themedInteractiveState(
                            interactionSource = rowInteractionSource,
                            shape = RectangleShape,
                        )
                        .audioClickable(
                            interactionSource = rowInteractionSource,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClick = onSelect,
                        )
                        .semantics(mergeDescendants = true) { selected = isSelected }
                        .testTag("build_linkset_outliner_row_${part.localId}"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing, Alignment.CenterVertically),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        Text(
                            text = "#${part.linkIndex}",
                            style = MaterialTheme.typography.labelMedium,
                            color = indexColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = part.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = textColor,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("build_linkset_outliner_name_${part.localId}"),
                        )
                    }
                    if (hasBadges) {
                        ThemedFlowActionRow(
                            horizontalSpacing = densityTokens.compactSpacing,
                            verticalSpacing = densityTokens.microSpacing,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showRootBadge) {
                                ThemedStatusBadge(
                                    label = viewerStringResource("world_inspector_linkset_root_badge", "Root"),
                                    tone = StatusBadgeTone.NEUTRAL,
                                    modifier = Modifier.testTag("build_linkset_outliner_badge_root_${part.localId}"),
                                )
                            }
                            if (part.isScripted) {
                                ThemedStatusBadge(
                                    label = viewerStringResource("world_area_search_scripted", "Scripted"),
                                    tone = StatusBadgeTone.PRIMARY,
                                    modifier = Modifier.testTag("build_linkset_outliner_badge_scripted_${part.localId}"),
                                )
                            }
                            if (part.isLocked) {
                                ThemedStatusBadge(
                                    label = viewerStringResource("world_build_studio_flag_locked", "Locked"),
                                    tone = StatusBadgeTone.WARNING,
                                    modifier = Modifier.testTag("build_linkset_outliner_badge_locked_${part.localId}"),
                                )
                            }
                        }
                    }
                }

                if (!stackTrailingActions) {
                    trailingActions()
                }
            }

            if (stackTrailingActions) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    trailingActions()
                }
            }
        }
    }
}

@Composable
fun OfflineBuildStudioLinksetOutlinerSection(
    state: OfflineBuildStudioState,
    prims: List<app.linkpoint.core.scene.SimObject>,
    onSelectPart: (BuildStudioOutlinerPart) -> Unit,
    onFocusPart: (BuildStudioOutlinerPart) -> Unit,
    onDelinkPart: (BuildStudioOutlinerPart) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    var expanded by remember { mutableStateOf(false) }

    val presetLabels = prims.associate { prim ->
        prim.localId to stringResource(OfflinePrimShapePreset.fromParams(prim.params).labelRes)
    }
    val parts = remember(state.revision, prims, presetLabels) {
        buildOfflineOutlinerParts(
            scene = state.scene,
            prims = prims,
            nameResolver = { prim ->
                state.inspectInfoFor(prim.localId)?.name?.takeIf { it.isNotBlank() }
                    ?: presetLabels[prim.localId]
                    ?: "#${prim.localId}"
            },
            isScriptedResolver = { localId -> state.isPrimScripted(localId) },
            isLockedResolver = { localId -> state.isPrimLocked(localId) },
        )
    }
    val selectedSet = remember(state.selectedLocalIds) { state.selectedLocalIds.toSet() }
    val activePart = parts.firstOrNull { it.localId == state.primarySelectedId } ?: parts.firstOrNull()
    val hasActiveMultiPrimLinkset = (activePart?.groupSize ?: 0) >= 2
    val summaryText = when {
        activePart == null -> viewerStringResource("offline_build_studio_empty_scene", "No prims in local scene yet. Tap Create Prim to start prototyping.")

        activePart.groupSize >= 2 -> {
            val roleText = if (activePart.isRoot) {
                viewerStringResource("world_build_studio_part_root_badge", "Root (1 of %1\$d)", activePart.groupSize)
            } else {
                viewerStringResource("world_build_studio_part_child_badge", "Child %1\$d of %2\$d", activePart.linkIndex, activePart.groupSize)
            }
            "${activePart.name} · $roleText"
        }

        else -> viewerPluralStringResource(
            "world_build_studio_outliner_scene_summary",
            "%1\$s · %2\$d prim",
            "%1\$s · %2\$d prims",
            parts.size,
            activePart.name,
            parts.size,
        )
    }
    val toggleCd = stringResource(
        if (expanded) {
            ViewerResourceBridge.stringResByName("world_inspector_linkset_toggle_collapse_cd", "Collapse linkset parts")
        } else {
            ViewerResourceBridge.stringResByName("world_inspector_linkset_toggle_expand_cd", "Expand linkset parts")
        },
    )

    ThemedSurface(
        containerColor = cs.surfaceContainerLow,
        shape = LocalLinkpointLook.current.tileShape,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("offline_build_prim_list"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing, vertical = densityTokens.microSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
        ) {
            if (hasActiveMultiPrimLinkset) {
                ThemedSwitchRow(
                    title = viewerStringResource("world_build_studio_edit_linked", "Edit linked"),
                    checked = state.editLinkedEnabled,
                    onCheckedChange = { enabled -> state.toggleEditLinked(enabled) },
                    modifier = Modifier.testTag("offline_build_outliner_edit_linked_toggle"),
                )
            }

            ThemedSurface(
                containerColor = contentCs.surfaceContainerHigh,
                useDefaultBorder = true,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedExpandableRow(
                    expanded = expanded,
                    onClick = { expanded = !expanded },
                    onClickLabel = toggleCd,
                    contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = densityTokens.microSpacing),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.testTag("offline_build_outliner_toggle"),
                ) {
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelLarge,
                        color = contentCs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (expanded) {
                BuildStudioLinksetOutliner(
                    outlinerKey = "offline_scene",
                    parts = parts,
                    selectedLocalIds = selectedSet,
                    canDelink = true,
                    showGroupCollapseToggles = true,
                    onSelectPart = onSelectPart,
                    onFocusPart = onFocusPart,
                    onDelinkPart = onDelinkPart,
                )
            }
        }
    }
}
