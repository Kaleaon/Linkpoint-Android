package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.addHudToolbarButton
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.moveHudToolbarButtonDown
import app.linkpoint.viewer.moveHudToolbarButtonUp
import app.linkpoint.viewer.removeHudToolbarButton
import app.linkpoint.viewer.setHudToolbarDisplayMode
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnGrid
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField

/**
 * Compact button embedded in [HudOverlayLayoutControls] to launch the Toolbar Buttons Toybox sheet.
 */
@Composable
internal fun HudToolbarCustomizeButton(
    onClick: () -> Unit,
    tagPrefix: String,
) {
    ThemedButton(
        onClick = onClick,
        variant = ThemedButtonVariant.TONAL,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("${tagPrefix}_customize_toolbar_buttons"),
    ) {
        Icon(
            imageVector = LinkpointIcons.System.SlidersHorizontal,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.microSpacing))
        Text(stringResource(R.string.hud_toolbar_customize_button))
    }
}

/**
 * Modal "Toolbar Buttons" Toybox sheet matching Second Life's `llfloatertoybox` and the approved
 * Linkpoint-Android design mockup (`a8308bcd752d44f298e01e6bc355959a`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HudToolbarToyboxSheet(
    host: ViewerHost,
    initialEdge: HudToolbarDockEdge = HudToolbarDockEdge.BOTTOM,
    onDismiss: () -> Unit,
) {
    val layout by host.hudToolbarLayoutSettings.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current
    var selectedEdge by remember(initialEdge) { mutableStateOf(initialEdge) }
    var searchQuery by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.hud_toolbar_buttons_title),
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "hud_toolbar_toybox_close",
        closeContentDescription = stringResource(R.string.hud_toolbar_close_cd),
        headerActions = {
            ThemedButton(
                onClick = {
                    resetHudToolbarLayoutSettingsWithUndo(
                        host = host,
                        ctx = ctx,
                        scope = scope,
                        snackbarHost = snackbarHost,
                    )
                },
                enabled = !layout.isDefault,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("hud_toolbar_toybox_reset"),
            ) {
                Text(stringResource(R.string.hud_toolbar_reset_button))
            }
        },
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
        modifier = Modifier.testTag("hud_toolbar_toybox_sheet"),
    ) {
        HudToolbarToyboxSheetBody(
            layout = layout,
            selectedEdge = selectedEdge,
            onSelectEdge = { selectedEdge = it },
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            onSelectDisplayMode = { mode -> host.setHudToolbarDisplayMode(selectedEdge, mode) },
            onMoveUp = { actionId -> host.moveHudToolbarButtonUp(selectedEdge, actionId) },
            onMoveDown = { actionId -> host.moveHudToolbarButtonDown(selectedEdge, actionId) },
            onRemove = { actionId -> host.removeHudToolbarButton(selectedEdge, actionId) },
            onAdd = { actionId -> host.addHudToolbarButton(selectedEdge, actionId) },
        )
    }
}

@Composable
internal fun HudToolbarToyboxSheetBody(
    layout: HudToolbarLayoutSettings,
    selectedEdge: HudToolbarDockEdge,
    onSelectEdge: (HudToolbarDockEdge) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectDisplayMode: (HudToolbarDisplayMode) -> Unit,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onRemove: (String) -> Unit,
    onAdd: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val ctx = LocalContext.current
    val activeIds = layout.buttonsFor(selectedEdge)
    val displayMode = layout.displayModeFor(selectedEdge)
    val maxCapacity = layout.maxButtonsFor(selectedEdge)
    val isFull = activeIds.size >= maxCapacity
    val activeSpecs = remember(activeIds) {
        activeIds.mapNotNull { HudToolbarActionCatalog.findById(it) }
    }
    val availableSpecs = remember(activeIds, searchQuery) {
        HudToolbarActionCatalog.filterAvailable(
            dockButtons = activeIds,
            query = searchQuery,
            labelProvider = { resId -> ctx.getString(resId) },
        )
    }
    val dockLabel = stringResource(hudToolbarDockLabelRes(selectedEdge))
    val dockSelectorCd = stringResource(R.string.hud_toolbar_dock_selector_cd)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hud_toolbar_toybox_body"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
    ) {
        // 1. Segmented three-tab dock selector (Bottom | Left | Right)
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = dockSelectorCd },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(densityTokens.microSpacing)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                for (edge in HudToolbarDockEdge.entries) {
                    val selected = edge == selectedEdge
                    ThemedChip(
                        selected = selected,
                        onClick = { onSelectEdge(edge) },
                        role = Role.Tab,
                        label = {
                            Text(
                                text = stringResource(hudToolbarDockLabelRes(edge)),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("hud_toolbar_dock_tab_${edge.key}"),
                    )
                }
            }
        }

        // 2. Display mode toggle row ("Button Style": Icons & Labels | Icons Only)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.hud_toolbar_button_style_label),
                style = MaterialTheme.typography.labelLarge,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    selected = displayMode == HudToolbarDisplayMode.ICONS_AND_LABELS,
                    onClick = { onSelectDisplayMode(HudToolbarDisplayMode.ICONS_AND_LABELS) },
                    label = {
                        Text(
                            text = stringResource(R.string.hud_toolbar_style_icons_and_labels),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("hud_toolbar_style_icons_and_labels"),
                )
                ThemedChip(
                    selected = displayMode == HudToolbarDisplayMode.ICONS_ONLY,
                    onClick = { onSelectDisplayMode(HudToolbarDisplayMode.ICONS_ONLY) },
                    label = {
                        Text(
                            text = stringResource(R.string.hud_toolbar_style_icons_only),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("hud_toolbar_style_icons_only"),
                )
            }
        }

        // 3. Active on <Dock> Dock section
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.hud_toolbar_active_section_header,
                        dockLabel.uppercase(),
                        activeSpecs.size,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("hud_toolbar_active_heading"),
                )
                if (isFull) {
                    Text(
                        text = stringResource(
                            R.string.hud_toolbar_dock_capacity_full,
                            activeSpecs.size,
                            maxCapacity,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        modifier = Modifier.testTag("hud_toolbar_capacity_full"),
                    )
                }
            }

            if (activeSpecs.isEmpty()) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hud_toolbar_empty_dock_notice"),
                ) {
                    Text(
                        text = stringResource(R.string.hud_toolbar_empty_dock),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(density.cardPadding),
                    )
                }
            } else {
                for ((index, spec) in activeSpecs.withIndex()) {
                    HudToolbarActiveActionRow(
                        spec = spec,
                        canMoveUp = index > 0,
                        canMoveDown = index < activeSpecs.lastIndex,
                        onMoveUp = { onMoveUp(spec.id) },
                        onMoveDown = { onMoveDown(spec.id) },
                        onRemove = { onRemove(spec.id) },
                    )
                }
            }
        }

        // 4. Available Actions section with search bar and 2-column grid
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.hud_toolbar_available_section_header),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurfaceVariant,
            )

            ThemedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                accessibilityLabel = stringResource(R.string.hud_toolbar_search_placeholder),
                placeholder = {
                    Text(
                        text = stringResource(R.string.hud_toolbar_search_placeholder),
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
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.testTag("hud_toolbar_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(R.string.hud_toolbar_search_clear_cd),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hud_toolbar_search_field"),
            )

            if (availableSpecs.isEmpty()) {
                Text(
                    text = stringResource(R.string.hud_toolbar_no_matching_actions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("hud_toolbar_no_matches"),
                )
            } else {
                AdaptiveTwoColumnGrid(
                    items = availableSpecs,
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = densityTokens.listSpacing,
                ) { spec, itemModifier ->
                    HudToolbarAvailableActionTile(
                        spec = spec,
                        enabled = !isFull,
                        onAdd = { onAdd(spec.id) },
                        modifier = itemModifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun HudToolbarActiveActionRow(
    spec: HudToolbarActionSpec,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val label = stringResource(spec.labelRes)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hud_toolbar_active_row_${spec.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .padding(
                    horizontal = density.menuItemHorizontalPadding,
                    vertical = densityTokens.microSpacing,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                ThemedIconButton(
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("hud_toolbar_move_up_${spec.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = stringResource(R.string.hud_toolbar_move_up_cd, label),
                        modifier = Modifier.size(20.dp),
                    )
                }
                ThemedIconButton(
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("hud_toolbar_move_down_${spec.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = stringResource(R.string.hud_toolbar_move_down_cd, label),
                        modifier = Modifier.size(20.dp),
                    )
                }
                ThemedIconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("hud_toolbar_remove_${spec.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.hud_toolbar_remove_action_cd, label),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HudToolbarAvailableActionTile(
    spec: HudToolbarActionSpec,
    enabled: Boolean,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val label = stringResource(spec.labelRes)
    val addCd = stringResource(R.string.hud_toolbar_add_action_cd, label)

    ThemedButton(
        onClick = onAdd,
        enabled = enabled,
        variant = ThemedButtonVariant.TONAL,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = addCd }
            .testTag("hud_toolbar_add_${spec.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = LinkpointIcons.Action.Add,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

internal fun hudToolbarDockLabelRes(edge: HudToolbarDockEdge): Int = when (edge) {
    HudToolbarDockEdge.BOTTOM -> R.string.hud_toolbar_dock_bottom
    HudToolbarDockEdge.LEFT -> R.string.hud_toolbar_dock_left
    HudToolbarDockEdge.RIGHT -> R.string.hud_toolbar_dock_right
}
