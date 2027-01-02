package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GroupTitleRegionRulesSnapshot
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTintedBadge
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Unified cross-group role titles subview with instant search, filter chips (`All`, `Assigned`,
 * `Active`), paced bulk hydration via [HydrateMissingGroupTitlesEffect], and per-region / default
 * auto-switch controls.
 */
@Composable
fun GroupsTitlesSubView(
    host: ViewerHost,
    groups: List<GroupInfo>,
    activeGroupId: UUID?,
    profiles: Map<UUID, GroupProfile>,
    titlesMap: Map<UUID, List<GroupTitle>>,
    currentRegionName: String?,
    rules: GroupTitleRegionRulesSnapshot,
    isConnected: Boolean,
    titleUpdateFailedMsg: String,
    runGroupInlineSessionAction: (String, () -> Unit) -> Unit,
    onSetAutoSwitchEnabled: (Boolean) -> Unit,
    onAssignRegion: (regionName: String, groupId: UUID, roleId: UUID) -> Unit,
    onClearRegion: (regionName: String) -> Unit,
    onToggleDefault: (groupId: UUID, roleId: UUID) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    val compactSpacing = look.densityTokens.compactSpacing
    val microSpacing = look.densityTokens.microSpacing
    val canSetGroup = rememberRlvaCanSetGroup(host)
    val cleanCurrentRegion = currentRegionName?.trim()?.takeIf { it.isNotEmpty() }

    HydrateMissingGroupTitlesEffect(
        groups = groups,
        titlesMap = titlesMap,
        isConnected = isConnected,
        sessionKey = host.session,
    ) { groupId ->
        host.session.requestGroupTitles(groupId)
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterMode by rememberSaveable { mutableStateOf(GroupTitleFilterMode.ALL) }
    val localeTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()

    val listResult = remember(
        groups,
        titlesMap,
        profiles,
        activeGroupId,
        cleanCurrentRegion,
        rules,
        searchQuery,
        filterMode,
        localeTags,
        defaultLocale,
    ) {
        GroupTitlesListModel.build(
            groups = groups,
            titlesMap = titlesMap,
            profiles = profiles,
            activeGroupId = activeGroupId,
            currentRegionName = cleanCurrentRegion,
            rules = rules,
            query = searchQuery,
            filterMode = filterMode,
            locale = defaultLocale,
        )
    }

    val activeGroup = activeGroupId?.let { id -> groups.firstOrNull { it.id == id } }
    val activeGroupName = activeGroup?.name?.ifBlank { null }
        ?: activeGroupId?.let { id -> profiles[id]?.name?.ifBlank { null } }
    val resolvedActiveTitle = activeGroupId?.let { id ->
        titlesMap[id]?.firstOrNull { it.selected }?.title?.ifBlank { null }
            ?: profiles[id]?.memberTitle?.ifBlank { null }
            ?: activeGroupName
            ?: "—"
    }

    ResponsiveLazyColumn(
        modifier = Modifier.fillMaxSize(),
        listModifier = Modifier.testTag("groups_titles_view"),
        maxWidth = 760.dp,
        applyShellOverlayBottomPadding = true,
    ) {
        item(key = "titles_summary_card") {
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("groups_titles_summary_card"),
                containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                accentBarColor = cs.primary,
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(microSpacing),
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.social_info_active_group_title_tag),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.primary,
                        )
                        if (activeGroupId != null && resolvedActiveTitle != null) {
                            Text(
                                text = resolvedActiveTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("groups_titles_active_value"),
                            )
                            Text(
                                text = activeGroupName ?: "—",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("groups_titles_active_group_name"),
                            )
                        } else {
                            Text(
                                text = stringResource(FeatureSocialR.string.social_info_active_group_title_none),
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.testTag("groups_titles_active_none"),
                            )
                        }
                    }

                    if (!canSetGroup) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("groups_titles_rlva_lock"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(compactSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.System.Locked,
                                contentDescription = null,
                                tint = contentCs.tertiary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(
                                    ViewerResourceBridge.stringResByName(
                                        "social_rlva_group_locked_notice",
                                        "Active group and title are locked by RLVa",
                                    ),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.tertiary,
                            )
                        }
                    }

                    ThemedHorizontalDivider()

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val useRow = !isCompactActionBarSpace(
                            maxWidth = maxWidth,
                            fontScale = currentEffectiveFontScale(),
                        )
                        MovableReflowRowOrColumn(
                            useRow = useRow,
                            horizontalSpacing = compactSpacing,
                            verticalSpacing = compactSpacing,
                            primaryRowModifier = { Modifier.weight(1f) },
                            secondaryRowModifier = { Modifier },
                            primaryColumnModifier = { Modifier.fillMaxWidth() },
                            secondaryColumnModifier = { Modifier.fillMaxWidth() },
                            primaryContent = { slotModifier ->
                                Text(
                                    text = stringResource(
                                        FeatureSocialR.string.group_titles_region_label,
                                        LocaleFormatters.isolateBidi(
                                            cleanCurrentRegion ?: stringResource(FeatureSocialR.string.group_titles_region_unknown),
                                        ),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = if (useRow) 1 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = slotModifier.testTag("groups_titles_current_region"),
                                )
                            },
                            secondaryContent = { slotModifier ->
                                val autoSwitchLabel = stringResource(FeatureSocialR.string.group_titles_auto_switch_by_region)
                                Row(
                                    modifier = slotModifier,
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = if (useRow) {
                                        Arrangement.spacedBy(compactSpacing)
                                    } else {
                                        Arrangement.SpaceBetween
                                    },
                                ) {
                                    Text(
                                        text = autoSwitchLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = if (useRow) 1 else 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = if (useRow) Modifier else Modifier.weight(1f),
                                    )
                                    if (!useRow) {
                                        Spacer(Modifier.width(compactSpacing))
                                    }
                                    ThemedSwitch(
                                        checked = rules.autoSwitchEnabled,
                                        onCheckedChange = onSetAutoSwitchEnabled,
                                        modifier = Modifier
                                            .semantics { contentDescription = autoSwitchLabel }
                                            .testTag("groups_titles_auto_switch_toggle"),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        item(key = "titles_search_and_filters") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedSearchTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    accessibilityLabel = stringResource(FeatureSocialR.string.group_titles_search_placeholder),
                    placeholder = { Text(stringResource(FeatureSocialR.string.group_titles_search_placeholder)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("groups_titles_search_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.ClearInput,
                                    contentDescription = stringResource(FeatureSocialR.string.group_titles_search_clear_cd),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("groups_titles_search_input"),
                )
                ThemedFlowActionRow(
                    modifier = Modifier
                        .selectableGroup()
                        .testTag("groups_titles_filter_chips"),
                    horizontalSpacing = compactSpacing,
                ) {
                    ThemedChip(
                        selected = filterMode == GroupTitleFilterMode.ALL,
                        onClick = { filterMode = GroupTitleFilterMode.ALL },
                        label = stringResource(FeatureSocialR.string.group_titles_filter_all),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("groups_titles_filter_all"),
                    )
                    val assignedLabel = if (listResult.assignedRowCount > 0) {
                        stringResource(
                            FeatureSocialR.string.group_titles_filter_assigned_count,
                            listResult.assignedRowCount,
                        )
                    } else {
                        stringResource(FeatureSocialR.string.group_titles_filter_assigned)
                    }
                    ThemedChip(
                        selected = filterMode == GroupTitleFilterMode.ASSIGNED,
                        onClick = { filterMode = GroupTitleFilterMode.ASSIGNED },
                        label = assignedLabel,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("groups_titles_filter_assigned"),
                    )
                    ThemedChip(
                        selected = filterMode == GroupTitleFilterMode.ACTIVE,
                        onClick = { filterMode = GroupTitleFilterMode.ACTIVE },
                        label = stringResource(FeatureSocialR.string.group_titles_filter_active),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("groups_titles_filter_active"),
                    )
                }
            }
        }

        if (isConnected && listResult.hydratingGroupCount > 0) {
            item(key = "titles_hydrating_notice") {
                Text(
                    text = pluralStringResource(
                        FeatureSocialR.plurals.group_titles_hydrating_hint,
                        listResult.hydratingGroupCount,
                        listResult.hydratingGroupCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("groups_titles_hydrating_hint"),
                )
            }
        }

        if (listResult.rows.isEmpty()) {
            item(key = "titles_empty_state") {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("groups_titles_empty_state"),
                ) {
                    val cardCs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank() || filterMode != GroupTitleFilterMode.ALL) {
                                stringResource(FeatureSocialR.string.group_titles_empty_filter)
                            } else {
                                stringResource(FeatureSocialR.string.group_titles_empty_none)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = cardCs.onSurfaceVariant,
                        )
                        if (searchQuery.isNotBlank() || filterMode != GroupTitleFilterMode.ALL) {
                            ThemedButton(
                                onClick = {
                                    searchQuery = ""
                                    filterMode = GroupTitleFilterMode.ALL
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("groups_titles_reset_filters"),
                            ) {
                                Text(stringResource(FeatureSocialR.string.group_titles_reset_filters))
                            }
                        }
                    }
                }
            }
        } else {
            items(
                items = listResult.rows,
                key = { "title_${it.groupId}_${it.roleId}" },
            ) { row ->
                GroupTitleRowCard(
                    row = row,
                    currentRegionName = cleanCurrentRegion,
                    canSetGroup = canSetGroup,
                    onActivate = {
                        runGroupInlineSessionAction(titleUpdateFailedMsg) {
                            if (row.groupId != activeGroupId) {
                                val activated = host.session.activateGroup(row.groupId)
                                if (!activated) return@runGroupInlineSessionAction
                            }
                            host.session.updateGroupTitle(row.groupId, row.roleId)
                        }
                    },
                    onAssignCurrentRegion = {
                        cleanCurrentRegion?.let { regionName ->
                            onAssignRegion(regionName, row.groupId, row.roleId)
                        }
                    },
                    onClearCurrentRegion = {
                        cleanCurrentRegion?.let { regionName ->
                            onClearRegion(regionName)
                        }
                    },
                    onToggleDefault = {
                        onToggleDefault(row.groupId, row.roleId)
                    },
                )
            }
        }

        item(key = "titles_no_active_group") {
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .testTag("group_title_no_active_group_row"),
                onClick = if (canSetGroup) {
                    {
                        runGroupInlineSessionAction(titleUpdateFailedMsg) {
                            val _ = host.session.activateGroup(null)
                        }
                    }
                } else {
                    null
                },
            ) {
                val cardCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(microSpacing),
                    ) {
                        Text(
                            text = stringResource(FeatureSocialR.string.group_titles_no_active_group_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(FeatureSocialR.string.group_titles_no_active_group_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = cardCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = if (canSetGroup) LinkpointIcons.Action.Close else LinkpointIcons.System.Locked,
                        contentDescription = null,
                        tint = if (canSetGroup) cardCs.onSurfaceVariant else cardCs.tertiary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupTitleRowCard(
    row: GroupTitleRowItem,
    currentRegionName: String?,
    canSetGroup: Boolean,
    onActivate: () -> Unit,
    onAssignCurrentRegion: () -> Unit,
    onClearCurrentRegion: () -> Unit,
    onToggleDefault: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing
    val compactSpacing = look.densityTokens.compactSpacing
    val microSpacing = look.densityTokens.microSpacing
    val rowTagSuffix = "${row.groupId}_${row.roleId}"

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("group_title_row_$rowTagSuffix"),
        onClick = if (canSetGroup) onActivate else null,
        containerColor = if (row.isActiveTag) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else null,
        borderColor = if (row.isActiveTag) cs.primary else null,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            val hasBadges = row.isActiveTag || row.isDefault || row.assignedRegions.isNotEmpty()
            if (hasBadges) {
                AdaptiveContentActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = compactSpacing,
                    verticalSpacing = microSpacing,
                    content = {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(microSpacing),
                        ) {
                            Text(
                                text = row.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = row.groupName,
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        if (row.isActiveTag) {
                            ThemedTintedBadge(
                                text = stringResource(FeatureSocialR.string.group_titles_badge_active),
                                tintColor = contentCs.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.testTag("group_title_badge_active_$rowTagSuffix"),
                            )
                        }
                        if (row.isDefault) {
                            ThemedTintedBadge(
                                text = stringResource(FeatureSocialR.string.group_titles_badge_default),
                                tintColor = contentCs.secondary,
                                modifier = Modifier.testTag("group_title_badge_default_$rowTagSuffix"),
                            )
                        }
                        row.assignedRegions.forEach { regionLabel ->
                            ThemedTintedBadge(
                                text = regionLabel,
                                tintColor = contentCs.onSurfaceVariant,
                            )
                        }
                    },
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(microSpacing),
                ) {
                    Text(
                        text = row.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = row.groupName,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = compactSpacing,
                verticalSpacing = compactSpacing,
            ) {
                if (currentRegionName != null) {
                    if (row.isAssignedToCurrentRegion) {
                        ThemedButton(
                            onClick = onClearCurrentRegion,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_title_clear_region_$rowTagSuffix"),
                        ) {
                            Text(
                                text = stringResource(FeatureSocialR.string.group_titles_action_clear_region),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        ThemedButton(
                            onClick = onAssignCurrentRegion,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_title_assign_region_$rowTagSuffix"),
                        ) {
                            Text(
                                text = stringResource(
                                    FeatureSocialR.string.group_titles_action_assign_region,
                                    LocaleFormatters.isolateBidi(currentRegionName),
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                ThemedButton(
                    onClick = onToggleDefault,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_title_default_$rowTagSuffix"),
                ) {
                    Text(
                        text = if (row.isDefault) {
                            stringResource(FeatureSocialR.string.group_titles_action_clear_default)
                        } else {
                            stringResource(FeatureSocialR.string.group_titles_action_set_default)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
