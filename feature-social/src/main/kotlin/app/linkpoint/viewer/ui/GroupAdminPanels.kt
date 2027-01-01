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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.CapabilityTechnicalDetailsDisclosure
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

const val GROUP_INLINE_LOAD_TIMEOUT_MS: Long = 10_000L

enum class GroupInlineLoadStatus {
    LOADING,
    FAILED,
}

data class GroupInlineLoadState(
    val status: GroupInlineLoadStatus = GroupInlineLoadStatus.LOADING,
    val errorMessage: String? = null,
)

data class GroupInlineLoaderController(
    val state: GroupInlineLoadState,
    val retry: () -> Unit,
)

@Composable
fun rememberGroupInlineLoader(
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
fun GroupInlineLoaderStateView(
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
            ThemedInlineStatusBanner(
                message = state.errorMessage.orEmpty(),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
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
                Text(stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
            }
        }
    }
}

/**
 * Populates the `Roles` tab inside [GroupsScreen]'s `LazyColumn`.
 * Gates creation, editing, and deletion on the resident's `effectivePowers`.
 */
fun LazyListScope.groupRolesTabContent(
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
            title = stringResource(FeatureSocialR.string.group_roles_panel_title),
            subtitle = stringResource(FeatureSocialR.string.group_roles_panel_subtitle),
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
                    Text(stringResource(FeatureSocialR.string.group_action_new_role))
                }
            }
        }
    }

    if (roles.isEmpty()) {
        item(key = "grp_roles_empty") {
            if (rolesLoadState != null && onRetryRoles != null) {
                GroupInlineLoaderStateView(
                    state = rolesLoadState,
                    loadingText = stringResource(FeatureSocialR.string.group_roles_empty),
                    onRetry = onRetryRoles,
                    loadingTestTag = "group_detail_roles_loading",
                    errorTestTag = "group_detail_roles_error",
                    retryTestTag = "group_detail_roles_retry",
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            } else {
                Text(
                    text = stringResource(FeatureSocialR.string.group_roles_empty),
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
fun GroupRoleAbilityChips(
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
        visibleAbilities.forEachIndexed { index, desc ->
            val label = stringResource(desc.labelRes)
            if (look.chipsEnabled) {
                ThemedSurface(shape = LocalLinkpointLook.current.tileShape, containerColor = chipColors.container) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = chipColors.content, modifier = Modifier.padding(horizontal = chipPad, vertical = 3.dp))
                }
            } else {
                if (index > 0) {
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.outlineVariant,
                        modifier = Modifier.clearAndSetSemantics {
                            testTag = "group_role_ability_separator_${index - 1}"
                        },
                    )
                }
                Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        if (overflowCount > 0) {
            val overflowText = pluralStringResource(ViewerResourceBridge.pluralResByName("group_role_abilities_overflow_chip", "+%1\$d more", "+%1\$d more"), overflowCount, overflowCount)
            if (look.chipsEnabled) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = LocalLinkpointLook.current.tileShape,
                    containerColor = cs.surfaceContainerHigh,
                    modifier = Modifier.testTag("group_role_abilities_overflow_chip"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(overflowText, style = MaterialTheme.typography.labelSmall, color = contentCs.onSurfaceVariant, modifier = Modifier.padding(horizontal = chipPad, vertical = 3.dp))
                }
            } else {
                if (visibleAbilities.isNotEmpty()) {
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.outlineVariant,
                        modifier = Modifier.clearAndSetSemantics {
                            testTag = "group_role_ability_overflow_separator"
                        },
                    )
                }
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
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTagForRoleId("group_role_card", role.roleId),
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                        color = contentCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedSurface(
                    shape = LocalLinkpointLook.current.tileShape,
                    containerColor = contentCs.surfaceContainerHigh,
                ) {
                    Text(
                        text = pluralStringResource(ViewerResourceBridge.pluralResByName("group_member_count", "%1\$d member", "%1\$d members"), role.memberCount, role.memberCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                    )
                }
            }

            if (role.description.isNotBlank()) {
                Text(
                    text = role.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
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
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(FeatureSocialR.string.group_role_action_edit))
                        }
                    }
                    if (canDelete) {
                        ThemedButton(
                            onClick = onDelete,
                            variant = ThemedButtonVariant.TEXT,
                            colors = ButtonDefaults.textButtonColors(contentColor = contentCs.error),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForRoleId("group_role_delete", role.roleId),
                        ) {
                            Icon(LinkpointIcons.Action.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(FeatureSocialR.string.group_role_action_delete))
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
fun LazyListScope.groupBansTabContent(
    banListState: GroupBanListState,
    canBanAccess: Boolean,
    knownNames: Map<UUID, String>,
    actionError: String?,
    onRefresh: () -> Unit,
    onAddBan: () -> Unit,
    onUnban: (GroupBanEntry) -> Unit,
    selectionMode: Boolean = false,
    onToggleSelectionMode: () -> Unit = {},
    selectedBanIds: Set<UUID> = emptySet(),
    onToggleBanSelected: (UUID) -> Unit = {},
    onBulkUnban: ((List<UUID>) -> Unit)? = null,
) {
    if (!canBanAccess) {
        item(key = "grp_bans_no_perm") {
            ThemedToolPanel(
                title = stringResource(FeatureSocialR.string.group_bans_panel_title),
                subtitle = stringResource(FeatureSocialR.string.group_bans_no_permission),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.System.PermissionsShield, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = stringResource(FeatureSocialR.string.group_bans_no_permission),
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
                title = stringResource(FeatureSocialR.string.group_bans_cap_unavailable_title),
                modifier = Modifier.testTag("group_bans_cap_unavailable"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(LinkpointIcons.Status.SecurityFailed, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = stringResource(FeatureSocialR.string.group_bans_cap_unavailable_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    CapabilityTechnicalDetailsDisclosure(
                        missingCapability = "GroupBanList",
                        testTagPrefix = "group_bans_capability_details",
                    )
                }
            }
        }
        return
    }

    item(key = "grp_bans_header") {
        ThemedToolPanel(
            title = stringResource(FeatureSocialR.string.group_bans_panel_title),
            subtitle = stringResource(FeatureSocialR.string.group_bans_panel_subtitle),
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
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureSocialR.string.group_action_ban_resident), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val refreshChip: @Composable () -> Unit = {
                ThemedChip(
                    label = stringResource(FeatureSocialR.string.group_action_refresh_bans),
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
            if (onBulkUnban != null && banListState.entries.isNotEmpty()) {
                GroupBansBulkSelectionRow(
                    entries = banListState.entries,
                    selectionMode = selectionMode,
                    selectedBanIds = selectedBanIds,
                    onToggleSelectionMode = onToggleSelectionMode,
                    onBulkUnban = onBulkUnban,
                )
            }
        }
    }

    val combinedError = actionError ?: banListState.error
    if (combinedError != null) {
        item(key = "grp_bans_error") {
            ThemedInlineStatusBanner(
                message = combinedError,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("group_bans_error"),
            )
        }
    }

    if (banListState.loading && banListState.entries.isEmpty()) {
        item(key = "grp_bans_loading") {
            SkeletonCardList(
                contentDescription = stringResource(FeatureSocialR.string.group_bans_loading),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
            )
        }
    } else if (banListState.entries.isEmpty()) {
        item(key = "grp_bans_empty") {
            Text(
                text = stringResource(FeatureSocialR.string.group_bans_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            )
        }
    } else {
        items(banListState.entries, key = { "ban_${it.agentId}" }) { entry ->
            GroupBanEntryCard(
                entry = entry,
                resolvedName = knownNames[entry.agentId]?.ifBlank { null } ?: "—",
                selectionMode = selectionMode,
                isBanSelected = entry.agentId in selectedBanIds,
                onToggleBanSelected = onToggleBanSelected,
                onUnban = onUnban,
            )
        }
    }
}
