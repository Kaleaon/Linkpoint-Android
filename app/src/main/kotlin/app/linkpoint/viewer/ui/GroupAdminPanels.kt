package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupBanEntry
import app.linkpoint.core.model.GroupBanListState
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

internal const val GROUP_INLINE_LOAD_TIMEOUT_MS: Long = 10_000L

internal enum class GroupInlineLoadStatus {
    LOADING,
    FAILED,
}

internal data class GroupInlineLoadState(
    val status: GroupInlineLoadStatus = GroupInlineLoadStatus.LOADING,
    val errorMessage: String? = null,
)

internal data class GroupInlineLoaderController(
    val state: GroupInlineLoadState,
    val retry: () -> Unit,
)

@Composable
internal fun rememberGroupInlineLoader(
    groupId: UUID?,
    hasData: Boolean,
    isConnected: Boolean,
    session: ViewerSession,
    disconnectedMessage: String,
    timeoutMessage: String,
    failureMessage: String,
    enabled: Boolean = true,
    timeoutMs: Long = GROUP_INLINE_LOAD_TIMEOUT_MS,
    request: (UUID) -> Unit,
): GroupInlineLoaderController {
    val context = LocalContext.current
    var retryNonce by remember(groupId) { mutableIntStateOf(0) }
    var loadState by remember(groupId) { mutableStateOf(GroupInlineLoadState()) }
    val currentHasData by rememberUpdatedState(hasData)
    val currentRequest by rememberUpdatedState(request)

    LaunchedEffect(groupId, isConnected, retryNonce, enabled) {
        if (!enabled || groupId == null) return@LaunchedEffect
        if (currentHasData) {
            if (isConnected) {
                val _ = runConnectedSessionAction(session) {
                    currentRequest(groupId)
                }
            }
            return@LaunchedEffect
        }
        loadState = GroupInlineLoadState(status = GroupInlineLoadStatus.LOADING)
        var errorMsg: String? = null
        val dispatched = try {
            runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMessage,
                onDisconnected = { errorMsg = it },
            ) {
                currentRequest(groupId)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            errorMsg = e.toUserFacingError(
                context = context,
                fallbackMessage = failureMessage,
                logTag = "GroupAdminPanels",
            )
            false
        }
        if (!dispatched) {
            loadState = GroupInlineLoadState(
                status = GroupInlineLoadStatus.FAILED,
                errorMessage = errorMsg ?: failureMessage,
            )
            return@LaunchedEffect
        }
        delay(timeoutMs)
        if (!currentHasData) {
            loadState = GroupInlineLoadState(
                status = GroupInlineLoadStatus.FAILED,
                errorMessage = timeoutMessage,
            )
        }
    }

    return GroupInlineLoaderController(
        state = loadState,
        retry = { retryNonce++ },
    )
}

@Composable
internal fun GroupInlineLoaderStateView(
    state: GroupInlineLoadState,
    loadingText: String,
    onRetry: () -> Unit,
    loadingTestTag: String,
    errorTestTag: String,
    retryTestTag: String,
    modifier: Modifier = Modifier,
    skeletonCount: Int = 3,
    skeletonMinHeight: Dp = StatePrimitivesDefaults.MIN_SKELETON_HEIGHT,
) {
    val cs = MaterialTheme.colorScheme
    if (state.status == GroupInlineLoadStatus.LOADING) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .linkpointPoliteStatus()
                .testTag(loadingTestTag),
        ) {
            SkeletonCardList(
                count = skeletonCount,
                contentDescription = loadingText,
                minHeight = skeletonMinHeight,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .testTag(errorTestTag),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedInlineStatusText(
                text = state.errorMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("${errorTestTag}_message"),
            )
            ThemedButton(
                onClick = onRetry,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(retryTestTag),
            ) {
                Text(stringResource(R.string.action_retry))
            }
        }
    }
}

/**
 * Populates the `Roles` tab inside [GroupsScreen]'s `LazyColumn`.
 * Gates creation, editing, and deletion on the resident's `effectivePowers`.
 */
internal fun LazyListScope.groupRolesTabContent(
    roles: List<GroupRoleData>,
    ownerRoleId: UUID,
    effectivePowers: Long,
    onCreateRole: () -> Unit,
    onEditRole: (GroupRoleData) -> Unit,
    onDeleteRole: (GroupRoleData) -> Unit,
    rolesLoadState: GroupInlineLoadState? = null,
    onRetryRoles: (() -> Unit)? = null,
) {
    val canCreate = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_CREATE)
    val canEdit = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_PROPERTIES) ||
        GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_CHANGE_ACTIONS)
    val canDelete = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_DELETE)

    item(key = "grp_roles_header") {
        ThemedToolPanel(
            title = stringResource(R.string.group_roles_panel_title),
            subtitle = stringResource(R.string.group_roles_panel_subtitle),
        ) {
            if (canCreate) {
                ThemedButton(
                    onClick = onCreateRole,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_new_role_button"),
                ) {
                    Icon(LinkpointIcons.Action.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(R.string.group_action_new_role))
                }
            }
        }
    }

    if (roles.isEmpty()) {
        item(key = "grp_roles_empty") {
            if (rolesLoadState != null && onRetryRoles != null) {
                GroupInlineLoaderStateView(
                    state = rolesLoadState,
                    loadingText = stringResource(R.string.group_roles_empty),
                    onRetry = onRetryRoles,
                    loadingTestTag = "group_detail_roles_loading",
                    errorTestTag = "group_detail_roles_error",
                    retryTestTag = "group_detail_roles_retry",
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            } else {
                Text(
                    text = stringResource(R.string.group_roles_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            }
        }
    } else {
        items(roles, key = { "role_${it.roleId}" }) { role ->
            val isEveryone = role.roleId == Messages.NULL_UUID
            val isOwners = ownerRoleId != Messages.NULL_UUID && role.roleId == ownerRoleId
            val allowDelete = canDelete && !isEveryone && !isOwners
            GroupRoleCard(
                role = role,
                canEdit = canEdit,
                canDelete = allowDelete,
                onEdit = { onEditRole(role) },
                onDelete = { onDeleteRole(role) },
            )
        }
    }
}

@Composable
internal fun GroupRoleAbilityChips(
    powers: Long,
    modifier: Modifier = Modifier,
    maxChips: Int? = null,
) {
    val activeAbilityLabels = remember(powers) {
        EDITABLE_GROUP_ABILITIES.filter { GroupPowers.hasPower(powers, it.bit) }
    }
    if (activeAbilityLabels.isEmpty()) return
    val visibleAbilities = if (maxChips != null) {
        activeAbilityLabels.take(maxChips)
    } else {
        activeAbilityLabels
    }
    val overflowCount = (activeAbilityLabels.size - visibleAbilities.size).coerceAtLeast(0)
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val chipColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
    val chipPad = LocalLinkpointDensity.current.textButtonHorizontalPadding
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        visibleAbilities.forEach { desc ->
            val label = stringResource(desc.labelRes)
            if (look.chipsEnabled) {
                ThemedSurface(shape = MaterialTheme.shapes.small, containerColor = chipColors.container) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = chipColors.content, modifier = Modifier.padding(horizontal = chipPad, vertical = 3.dp))
                }
            } else {
                Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        if (overflowCount > 0) {
            val overflowText = pluralStringResource(R.plurals.group_role_abilities_overflow_chip, overflowCount, overflowCount)
            if (look.chipsEnabled) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.surfaceContainerHigh,
                    borderColor = cs.outlineVariant,
                    modifier = Modifier.testTag("group_role_abilities_overflow_chip"),
                ) {
                    Text(overflowText, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = chipPad, vertical = 3.dp))
                }
            } else {
                Text(overflowText, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.testTag("group_role_abilities_overflow_chip"))
            }
        }
    }
}

@Composable
private fun GroupRoleCard(
    role: GroupRoleData,
    canEdit: Boolean,
    canDelete: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTagForRoleId("group_role_card", role.roleId),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = role.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = role.title.ifBlank { "—" },
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedSurface(
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.surfaceContainerHigh,
                    border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                ) {
                    Text(
                        text = pluralStringResource(R.plurals.group_member_count, role.memberCount, role.memberCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                    )
                }
            }

            if (role.description.isNotBlank()) {
                Text(
                    text = role.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }

            GroupRoleAbilityChips(
                powers = role.powers,
                maxChips = 4,
            )

            if (canEdit || canDelete) {
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) {
                    if (canEdit) {
                        ThemedButton(
                            onClick = onEdit,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForRoleId("group_role_edit", role.roleId),
                        ) {
                            Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.group_role_action_edit))
                        }
                    }
                    if (canDelete) {
                        ThemedButton(
                            onClick = onDelete,
                            variant = ThemedButtonVariant.TEXT,
                            colors = ButtonDefaults.textButtonColors(contentColor = cs.error),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForRoleId("group_role_delete", role.roleId),
                        ) {
                            Icon(LinkpointIcons.Action.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.group_role_action_delete))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Populates the `Bans` tab inside [GroupsScreen]'s `LazyColumn`.
 * Gracefully shows unavailable state when `GroupBanList` capability is omitted by the region,
 * or permission notice when the resident lacks `GROUP_BAN_ACCESS`.
 */
internal fun LazyListScope.groupBansTabContent(
    banListState: GroupBanListState,
    canBanAccess: Boolean,
    knownNames: Map<UUID, String>,
    actionError: String?,
    onRefresh: () -> Unit,
    onAddBan: () -> Unit,
    onUnban: (GroupBanEntry) -> Unit,
) {
    if (!canBanAccess) {
        item(key = "grp_bans_no_perm") {
            ThemedToolPanel(
                title = stringResource(R.string.group_bans_panel_title),
                subtitle = stringResource(R.string.group_bans_no_permission),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.System.PermissionsShield, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = stringResource(R.string.group_bans_no_permission),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    if (!banListState.capAvailable) {
        item(key = "grp_bans_unavailable") {
            ThemedToolPanel(
                title = stringResource(R.string.group_bans_cap_unavailable_title),
                modifier = Modifier.testTag("group_bans_cap_unavailable"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.Status.SecurityFailed, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = stringResource(R.string.group_bans_cap_unavailable_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    item(key = "grp_bans_header") {
        ThemedToolPanel(
            title = stringResource(R.string.group_bans_panel_title),
            subtitle = stringResource(R.string.group_bans_panel_subtitle),
        ) {
            val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            val banButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                ThemedButton(
                    onClick = onAddBan,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_ban_resident_button"),
                ) {
                    Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.group_action_ban_resident), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val refreshChip: @Composable () -> Unit = {
                ThemedChip(
                    label = stringResource(R.string.group_action_refresh_bans),
                    icon = LinkpointIcons.Action.Refresh,
                    onClick = onRefresh,
                    modifier = Modifier.testTag("group_bans_refresh_button"),
                )
            }
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isCompact = isCompactActionBarSpace(
                    maxWidth = maxWidth,
                    fontScale = currentEffectiveFontScale(),
                )
                if (!isCompact) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        banButton(Modifier.weight(1f))
                        refreshChip()
                    }
                } else {
                    ThemedFlowActionRow(
                        horizontalSpacing = listSpacing,
                        verticalSpacing = listSpacing,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        banButton(Modifier)
                        refreshChip()
                    }
                }
            }
        }
    }

    val combinedError = actionError ?: banListState.error
    if (combinedError != null) {
        item(key = "grp_bans_error") {
            ThemedInlineStatusText(
                text = combinedError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("group_bans_error"),
            )
        }
    }

    if (banListState.loading && banListState.entries.isEmpty()) {
        item(key = "grp_bans_loading") {
            SkeletonCardList(
                contentDescription = stringResource(R.string.group_bans_loading),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
            )
        }
    } else if (banListState.entries.isEmpty()) {
        item(key = "grp_bans_empty") {
            Text(
                text = stringResource(R.string.group_bans_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            )
        }
    } else {
        items(banListState.entries, key = { "ban_${it.agentId}" }) { entry ->
            val resolvedName = knownNames[entry.agentId]?.ifBlank { null } ?: "—"
            val dateDisplay = entry.banDateIso.ifBlank { "—" }
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("group_ban_row_${entry.agentId}"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                        Text(
                            text = resolvedName,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.group_ban_date_label, dateDisplay),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = entry.agentId.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = { onUnban(entry) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_unban_${entry.agentId}"),
                    ) {
                        Text(stringResource(R.string.group_action_unban))
                    }
                }
            }
        }
    }
}
