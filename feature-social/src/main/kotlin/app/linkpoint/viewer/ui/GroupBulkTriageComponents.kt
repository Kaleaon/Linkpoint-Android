package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.group.GroupMemberInactivityFilter
import app.linkpoint.core.group.GroupMemberSortMode
import app.linkpoint.core.model.GroupBanEntry
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeFailureCode
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSelectionActionBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedInteractiveState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Formats a scheduled epoch-millis timestamp for concise display in strips and cards. */
fun formatScheduledNoticeTime(
    scheduledAtMs: Long,
    locale: Locale = Locale.getDefault(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val dt = Instant.ofEpochMilli(scheduledAtMs).atZone(zoneId).toLocalDateTime()
    return dt.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(locale))
}

/**
 * Compact summary strip shown at the top of the Members tab when one or more scheduled
 * or due-offline notices exist for the current group (matches approved mockup).
 */
@Composable
fun ScheduledNoticesSummaryStrip(
    scheduledNotices: List<ScheduledGroupNotice>,
    onManageClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = remember(scheduledNotices) {
        scheduledNotices.filter {
            it.status == ScheduledNoticeStatus.PENDING || it.status == ScheduledNoticeStatus.DUE_OFFLINE
        }
    }
    if (active.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val nextNotice = active.minByOrNull { it.scheduledAtMs } ?: return
    val dueOfflineCount = active.count { it.status == ScheduledNoticeStatus.DUE_OFFLINE }
    val summaryText = if (dueOfflineCount > 0) {
        pluralStringResource(
            FeatureSocialR.plurals.group_scheduled_notices_due_offline_strip,
            dueOfflineCount,
            dueOfflineCount,
        )
    } else {
        val nextLabel = formatScheduledNoticeTime(nextNotice.scheduledAtMs)
        pluralStringResource(
            FeatureSocialR.plurals.group_scheduled_notices_strip_summary,
            active.size,
            active.size,
            nextLabel,
        )
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag("group_scheduled_notices_summary_strip"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.cardPadding,
                    ),
                    vertical = density.microSpacing,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.History,
                contentDescription = null,
                tint = if (dueOfflineCount > 0) contentCs.error else contentCs.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ThemedButton(
                onClick = onManageClick,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_scheduled_notices_manage_btn"),
            ) {
                Text(stringResource(FeatureSocialR.string.group_scheduled_notices_manage))
            }
        }
    }
}

/**
 * Inactivity filter chips (`All`, `>30d`, `>90d`, `Unknown`), last-login sort menu, and
 * multi-select toggle / `Select all (N)` action row for the Members tab.
 */
@Composable
fun GroupMembersInactivityFilterRow(
    inactivityFilter: GroupMemberInactivityFilter,
    onInactivityFilterChange: (GroupMemberInactivityFilter) -> Unit,
    sortMode: GroupMemberSortMode,
    onSortModeChange: (GroupMemberSortMode) -> Unit,
    canBulkTriage: Boolean,
    selectionMode: Boolean,
    onToggleSelectionMode: () -> Unit,
    eligibleVisibleCount: Int,
    allEligibleSelected: Boolean,
    onToggleSelectAllVisible: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                itemVerticalAlignment = Alignment.CenterVertically,
                fillMaxWidth = false,
            ) {
                GroupMemberInactivityFilter.entries.forEach { filter ->
                    val labelRes = when (filter) {
                        GroupMemberInactivityFilter.ALL -> FeatureSocialR.string.group_members_filter_all
                        GroupMemberInactivityFilter.OVER_30_DAYS -> FeatureSocialR.string.group_members_filter_over_30d
                        GroupMemberInactivityFilter.OVER_90_DAYS -> FeatureSocialR.string.group_members_filter_over_90d
                        GroupMemberInactivityFilter.UNKNOWN -> FeatureSocialR.string.group_members_filter_unknown
                    }
                    val tagSuffix = when (filter) {
                        GroupMemberInactivityFilter.ALL -> "all"
                        GroupMemberInactivityFilter.OVER_30_DAYS -> "30d"
                        GroupMemberInactivityFilter.OVER_90_DAYS -> "90d"
                        GroupMemberInactivityFilter.UNKNOWN -> "unknown"
                    }
                    ThemedChip(
                        selected = inactivityFilter == filter,
                        onClick = { onInactivityFilterChange(filter) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_members_inactivity_chip_$tagSuffix"),
                    )
                }
            }

            Box {
                val sortLabelRes = when (sortMode) {
                    GroupMemberSortMode.DEFAULT -> FeatureSocialR.string.group_members_sort_default
                    GroupMemberSortMode.LAST_LOGIN_OLDEST -> FeatureSocialR.string.group_members_sort_oldest
                    GroupMemberSortMode.LAST_LOGIN_RECENT -> FeatureSocialR.string.group_members_sort_recent
                    GroupMemberSortMode.NAME_ASC -> FeatureSocialR.string.group_members_sort_name
                }
                ThemedChip(
                    selected = sortMode != GroupMemberSortMode.DEFAULT,
                    onClick = { sortMenuExpanded = true },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Sort,
                            contentDescription = stringResource(FeatureSocialR.string.group_members_sort_cd),
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(stringResource(sortLabelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_members_sort_button"),
                )
                ThemedDropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false },
                ) {
                    GroupMemberSortMode.entries.forEach { mode ->
                        val modeLabelRes = when (mode) {
                            GroupMemberSortMode.DEFAULT -> FeatureSocialR.string.group_members_sort_default
                            GroupMemberSortMode.LAST_LOGIN_OLDEST -> FeatureSocialR.string.group_members_sort_oldest
                            GroupMemberSortMode.LAST_LOGIN_RECENT -> FeatureSocialR.string.group_members_sort_recent
                            GroupMemberSortMode.NAME_ASC -> FeatureSocialR.string.group_members_sort_name
                        }
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(modeLabelRes)) },
                            selected = sortMode == mode,
                            trailingIcon = if (sortMode == mode) {
                                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                            } else {
                                null
                            },
                            onClick = {
                                onSortModeChange(mode)
                                sortMenuExpanded = false
                            },
                            modifier = Modifier.testTag("group_members_sort_option_${mode.name.lowercase()}"),
                        )
                    }
                }
            }

            if (canBulkTriage) {
                ThemedButton(
                    onClick = onToggleSelectionMode,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_members_selection_mode_toggle"),
                ) {
                    Text(
                        stringResource(
                            if (selectionMode) {
                                ViewerResourceBridge.stringResByName("action_cancel")
                            } else {
                                FeatureSocialR.string.group_members_bulk_select
                            },
                        ),
                    )
                }
                if (selectionMode) {
                    ThemedButton(
                        onClick = onToggleSelectAllVisible,
                        enabled = eligibleVisibleCount > 0,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_members_select_all_btn"),
                    ) {
                        Text(
                            if (allEligibleSelected && eligibleVisibleCount > 0) {
                                stringResource(FeatureSocialR.string.group_members_bulk_clear_selection)
                            } else {
                                stringResource(FeatureSocialR.string.group_members_bulk_select_all, eligibleVisibleCount)
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Sticky bottom bulk action bar displayed while Members selection mode is active.
 * Shows selected count on the left and `Roles`, `Eject`, and `Ban` actions on the right.
 */
@Composable
fun GroupMembersBulkActionBar(
    selectedCount: Int,
    canManageRoles: Boolean,
    canEject: Boolean,
    canBan: Boolean,
    isConnected: Boolean,
    applyOverlayBottomPadding: Boolean,
    onBulkRoles: () -> Unit,
    onBulkEject: () -> Unit,
    onBulkBan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val hasSelection = selectedCount > 0

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.surfaceContainer)
            .testTag("group_members_bulk_action_bar"),
    ) {
        ThemedHorizontalDivider()
        ThemedSelectionActionBar(
            role = ThemedSurfaceRole.PANEL,
            shape = RectangleShape,
            containerColor = cs.surfaceContainer,
            contentPadding = PaddingValues(
                horizontal = density.screenPadding,
                vertical = density.menuItemVerticalPadding,
            ),
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
            modifier = Modifier
                .then(if (applyOverlayBottomPadding) Modifier.shellOverlayBottomPadding() else Modifier),
            summary = {
                Text(
                    text = pluralStringResource(
                        FeatureSocialR.plurals.group_members_selected_count,
                        selectedCount,
                        selectedCount,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("group_members_selected_count_label"),
                )
            },
            actions = {
                if (canManageRoles) {
                    ThemedButton(
                        onClick = onBulkRoles,
                        enabled = hasSelection && isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_members_bulk_roles_btn"),
                    ) {
                        Text(stringResource(FeatureSocialR.string.group_members_bulk_action_roles))
                    }
                }
                if (canEject) {
                    ThemedButton(
                        onClick = onBulkEject,
                        enabled = hasSelection && isConnected,
                        variant = ThemedButtonVariant.TONAL,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = cs.errorContainer,
                            contentColor = cs.onErrorContainer,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_members_bulk_eject_btn"),
                    ) {
                        Text(stringResource(FeatureSocialR.string.group_members_bulk_action_eject))
                    }
                }
                if (canBan) {
                    ThemedButton(
                        onClick = onBulkBan,
                        enabled = hasSelection && isConnected,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.error,
                            contentColor = cs.onError,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_members_bulk_ban_btn"),
                    ) {
                        Text(stringResource(FeatureSocialR.string.group_members_bulk_action_ban))
                    }
                }
            },
        )
    }
}

/** Bulk destructive action kind for [BulkMemberSafetyConfirmDialog]. */
enum class BulkMemberActionKind {
    EJECT,
    BAN,
}

/**
 * Safety confirmation dialog required before every bulk Eject or bulk Ban.
 * Lists the selected resident count, warns when owners or self were skipped, and requires
 * explicit confirmation.
 */
@Composable
fun BulkMemberSafetyConfirmDialog(
    actionKind: BulkMemberActionKind,
    groupName: String,
    selectedCount: Int,
    skippedProtectedCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (actionKind) {
        BulkMemberActionKind.EJECT -> pluralStringResource(
            FeatureSocialR.plurals.group_bulk_eject_confirm_title,
            selectedCount,
            selectedCount,
        )

        BulkMemberActionKind.BAN -> pluralStringResource(
            FeatureSocialR.plurals.group_bulk_ban_confirm_title,
            selectedCount,
            selectedCount,
        )
    }
    val body = when (actionKind) {
        BulkMemberActionKind.EJECT -> pluralStringResource(
            FeatureSocialR.plurals.group_bulk_eject_confirm_body,
            selectedCount,
            selectedCount,
            groupName,
        )

        BulkMemberActionKind.BAN -> pluralStringResource(
            FeatureSocialR.plurals.group_bulk_ban_confirm_body,
            selectedCount,
            selectedCount,
            groupName,
        )
    }
    val confirmLabel = when (actionKind) {
        BulkMemberActionKind.EJECT -> stringResource(ViewerResourceBridge.stringResByName("group_eject_confirm_action"))
        BulkMemberActionKind.BAN -> stringResource(FeatureSocialR.string.group_ban_confirm_action)
    }

    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
            ThemedButton(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.error,
                    contentColor = contentCs.onError,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_bulk_safety_confirm_btn"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_bulk_safety_cancel_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel")))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(text = body, style = MaterialTheme.typography.bodyMedium)
            if (skippedProtectedCount > 0) {
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        ViewerResourceBridge.pluralResByName("group_bulk_protected_skipped_warning"),
                        skippedProtectedCount,
                        skippedProtectedCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("group_bulk_protected_warning"),
                )
            }
        }
    }
}

/**
 * Dialog for adding or removing one or more roles across multiple selected members in one UDP batch.
 */
@Composable
fun BulkAssignRolesDialog(
    memberCount: Int,
    roles: List<GroupRoleData>,
    ownerRoleId: UUID,
    effectivePowers: Long,
    isConnected: Boolean,
    onApply: (addRoleIds: Set<UUID>, removeRoleIds: Set<UUID>) -> String?,
    onDismiss: () -> Unit,
) {
    val canAssign = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_ASSIGN_MEMBER)
    val canRemove = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_REMOVE_MEMBER)
    var addMode by remember { mutableStateOf(canAssign || !canRemove) }
    var selectedRoleIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var submitError by remember { mutableStateOf<String?>(null) }
    val selectRoleRequiredMsg = stringResource(FeatureSocialR.string.group_bulk_roles_select_required)

    ThemedDialog(
        title = pluralStringResource(FeatureSocialR.plurals.group_bulk_roles_title, memberCount, memberCount),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = {
                    if (selectedRoleIds.isEmpty()) {
                        submitError = selectRoleRequiredMsg
                    } else {
                        submitError = null
                        val addIds = if (addMode) selectedRoleIds else emptySet()
                        val removeIds = if (addMode) emptySet() else selectedRoleIds
                        val err = onApply(addIds, removeIds)
                        if (err == null) {
                            onDismiss()
                        } else {
                            submitError = err
                        }
                    }
                },
                enabled = isConnected,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_bulk_roles_apply_btn"),
            ) {
                Text(stringResource(FeatureSocialR.string.group_assign_roles_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_bulk_roles_reconnecting_banner")
            }
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (canAssign) {
                    ThemedChip(
                        selected = addMode,
                        onClick = {
                            addMode = true
                            submitError = null
                        },
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("group_bulk_roles_mode_add"))) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_bulk_roles_mode_add"),
                    )
                }
                if (canRemove) {
                    ThemedChip(
                        selected = !addMode,
                        onClick = {
                            addMode = false
                            selectedRoleIds = selectedRoleIds - ownerRoleId
                            submitError = null
                        },
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("group_bulk_roles_mode_remove"))) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_bulk_roles_mode_remove"),
                    )
                }
            }

            val editableRoles = remember(roles, addMode, ownerRoleId) {
                roles.filter { role ->
                    role.roleId != Messages.NULL_UUID &&
                        !(!addMode && ownerRoleId != Messages.NULL_UUID && role.roleId == ownerRoleId)
                }
            }
            if (editableRoles.isEmpty()) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_assign_roles_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                editableRoles.forEach { role ->
                    val checked = role.roleId in selectedRoleIds
                    GroupAdminSwitchRow(
                        label = role.name.ifBlank { "—" },
                        description = role.title.ifBlank { null },
                        checked = checked,
                        enabled = true,
                        onCheckedChange = { next ->
                            selectedRoleIds = if (next) selectedRoleIds + role.roleId else selectedRoleIds - role.roleId
                            submitError = null
                        },
                        modifier = Modifier.testTagForRoleId("group_bulk_role_switch", role.roleId),
                    )
                }
            }

            if (submitError != null) {
                ThemedInlineStatusBanner(
                    message = submitError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_bulk_roles_error"),
                )
            }
        }
    }
}

/** Maps each persisted [ScheduledNoticeFailureCode] exhaustively to a localized string resource. */
@StringRes
fun ScheduledNoticeFailureCode.messageResId(): Int = when (this) {
    ScheduledNoticeFailureCode.INVALID_GROUP_ID -> ViewerResourceBridge.stringResByName("group_scheduled_notice_error_invalid_group")
    ScheduledNoticeFailureCode.RLVA_RESTRICTED -> ViewerResourceBridge.stringResByName("inventory_share_blocked_rlva")
    ScheduledNoticeFailureCode.INVALID_ATTACHMENT_ID -> ViewerResourceBridge.stringResByName("group_scheduled_notice_error_invalid_attachment")
    ScheduledNoticeFailureCode.ATTACHMENT_NOT_FOUND -> ViewerResourceBridge.stringResByName("group_scheduled_notice_error_attachment_unavailable")
    ScheduledNoticeFailureCode.ATTACHMENT_LIBRARY_ITEM -> ViewerResourceBridge.stringResByName("group_notice_attachment_blocked_library_item")
    ScheduledNoticeFailureCode.ATTACHMENT_CURRENT_OUTFIT_ITEM -> ViewerResourceBridge.stringResByName("group_notice_attachment_blocked_current_outfit_item")
    ScheduledNoticeFailureCode.ATTACHMENT_TRASH_ITEM -> ViewerResourceBridge.stringResByName("group_notice_attachment_blocked_trash_item")
    ScheduledNoticeFailureCode.ATTACHMENT_LINK_ITEM -> ViewerResourceBridge.stringResByName("group_notice_attachment_blocked_link_item")
    ScheduledNoticeFailureCode.ATTACHMENT_MISSING_COPY_OR_TRANSFER -> UiComponentsR.string.inventory_share_group_notice_copy_transfer_required
    ScheduledNoticeFailureCode.SEND_FAILED -> ViewerResourceBridge.stringResByName("group_scheduled_notice_error_send_failed")
}

/**
 * Displays scheduled and due-offline notices for the current group inside the Notices tab,
 * with one-tap "Send now" (when connected) and "Cancel" actions.
 */
@Composable
fun ScheduledNoticesQueueCard(
    scheduledNotices: List<ScheduledGroupNotice>,
    isConnected: Boolean,
    onSendNow: (ScheduledGroupNotice) -> Unit,
    onCancelNotice: (ScheduledGroupNotice) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible = remember(scheduledNotices) {
        scheduledNotices.filter { it.status != ScheduledNoticeStatus.CANCELLED }
    }
    if (visible.isEmpty()) return
    val density = LocalLinkpointDensity.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("group_scheduled_notices_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        ThemedSectionTitle(
            title = stringResource(ViewerResourceBridge.stringResByName("group_scheduled_notices_section_title")),
            modifier = Modifier.testTag("group_scheduled_notices_heading"),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            visible.forEach { notice ->
                val statusLabel = when (notice.status) {
                    ScheduledNoticeStatus.PENDING -> stringResource(
                        FeatureSocialR.string.group_scheduled_notice_status_pending,
                        formatScheduledNoticeTime(notice.scheduledAtMs),
                    )

                    ScheduledNoticeStatus.DUE_OFFLINE -> stringResource(FeatureSocialR.string.group_scheduled_notice_status_due_offline)

                    ScheduledNoticeStatus.SENT -> stringResource(FeatureSocialR.string.group_scheduled_notice_status_sent)

                    ScheduledNoticeStatus.FAILED -> notice.lastErrorCode?.let { failureCode ->
                        stringResource(
                            FeatureSocialR.string.group_scheduled_notice_status_failed_detail,
                            stringResource(failureCode.messageResId()),
                        )
                    } ?: stringResource(ViewerResourceBridge.stringResByName("group_scheduled_notice_status_failed"))

                    ScheduledNoticeStatus.CANCELLED -> ""
                }
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("group_scheduled_notice_card_${notice.id}"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        Text(
                            text = notice.subject,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = when (notice.status) {
                                ScheduledNoticeStatus.DUE_OFFLINE, ScheduledNoticeStatus.FAILED -> contentCs.error
                                ScheduledNoticeStatus.SENT -> contentCs.primary
                                else -> contentCs.onSurfaceVariant
                            },
                        )
                        if (!notice.attachmentName.isNullOrBlank()) {
                            Text(
                                text = notice.attachmentName.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (notice.status != ScheduledNoticeStatus.SENT) {
                            ThemedFlowActionRow(itemVerticalAlignment = Alignment.CenterVertically) {
                                ThemedButton(
                                    onClick = { onSendNow(notice) },
                                    enabled = isConnected,
                                    variant = ThemedButtonVariant.TONAL,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("group_scheduled_notice_send_now_${notice.id}"),
                                ) {
                                    Text(stringResource(FeatureSocialR.string.group_scheduled_notice_send_now))
                                }
                                ThemedButton(
                                    onClick = { onCancelNotice(notice) },
                                    variant = ThemedButtonVariant.TEXT,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("group_scheduled_notice_cancel_${notice.id}"),
                                ) {
                                    Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel")))
                                }
                            }
                        } else {
                            ThemedButton(
                                onClick = { onCancelNotice(notice) },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("group_scheduled_notice_dismiss_${notice.id}"),
                            ) {
                                Text(stringResource(ViewerResourceBridge.stringResByName("action_close")))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Multi-select toggle and bulk unban action row for the Group Bans tab. */
@Composable
fun GroupBansBulkSelectionRow(
    entries: List<GroupBanEntry>,
    selectionMode: Boolean,
    selectedBanIds: Set<UUID>,
    onToggleSelectionMode: () -> Unit,
    onBulkUnban: (List<UUID>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    ThemedFlowActionRow(
        modifier = modifier,
        horizontalSpacing = listSpacing,
        verticalSpacing = listSpacing,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedChip(
            label = stringResource(
                if (selectionMode) ViewerResourceBridge.stringResByName("action_cancel") else FeatureSocialR.string.group_members_bulk_select,
            ),
            selected = selectionMode,
            onClick = onToggleSelectionMode,
            modifier = Modifier.testTag("group_bans_selection_toggle"),
        )
        if (selectionMode) {
            val validSelected = entries
                .map { it.agentId }
                .filter { it in selectedBanIds }
            ThemedButton(
                onClick = { onBulkUnban(validSelected) },
                enabled = validSelected.isNotEmpty(),
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_bans_bulk_unban_button"),
            ) {
                Text(
                    pluralStringResource(
                        FeatureSocialR.plurals.group_bans_bulk_unban_action,
                        validSelected.size,
                        validSelected.size,
                    ),
                )
            }
        }
    }
}

/** Group ban entry card supporting both single-item unban and multi-select bulk unban. */
@Composable
fun GroupBanEntryCard(
    entry: GroupBanEntry,
    resolvedName: String,
    selectionMode: Boolean,
    isBanSelected: Boolean,
    onToggleBanSelected: (UUID) -> Unit,
    onUnban: (GroupBanEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dateDisplay = entry.banDateIso.ifBlank { "—" }
    val selectionInteractionSource = if (selectionMode) remember { MutableInteractionSource() } else null
    val cardShape = LocalLinkpointLook.current.cardShape
    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (selectionMode && selectionInteractionSource != null) {
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .themedInteractiveState(
                            interactionSource = selectionInteractionSource,
                            shape = cardShape,
                        )
                        .audioToggleable(
                            value = isBanSelected,
                            interactionSource = selectionInteractionSource,
                            indication = LocalIndication.current,
                            role = Role.Checkbox,
                            onValueChange = { onToggleBanSelected(entry.agentId) },
                        )
                } else {
                    Modifier
                },
            )
            .testTag("group_ban_row_${entry.agentId}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (selectionMode) {
                ThemedCheckbox(
                    checked = isBanSelected,
                    onCheckedChange = null,
                    modifier = Modifier.testTag("group_ban_checkbox_${entry.agentId}"),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = resolvedName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(FeatureSocialR.string.group_ban_date_label, dateDisplay),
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
            if (!selectionMode) {
                ThemedButton(
                    onClick = { onUnban(entry) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_unban_${entry.agentId}"),
                ) {
                    Text(stringResource(FeatureSocialR.string.group_action_unban))
                }
            }
        }
    }
}
