package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BoxItemAuditResult
import app.linkpoint.core.model.BoxPackagingWarning
import app.linkpoint.core.model.BoxPermissionPreset
import app.linkpoint.core.model.BoxPreflightAuditReport
import app.linkpoint.core.model.BoxPreflightAuditor
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TaskItemCopyResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

private enum class BulkScriptAction {
    RESET_ALL,
    STOP_ALL,
}

@Composable
fun BuildStudioContentsTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    items: List<TaskInventoryItem>?,
    loadState: TaskInventoryLoadState?,
    scriptStatusMap: Map<Pair<UUID, UUID>, ScriptRunStatus>,
    isConnected: Boolean = backend.canMutate,
    rlvaAllowsEdit: Boolean = true,
    rlvaAllowsViewNote: Boolean = true,
    rlvaAllowsViewScript: Boolean = true,
    host: ViewerHost? = null,
    copyingContents: Boolean = false,
    copyWearFeedback: AsyncActionFeedback = AsyncActionFeedback.Idle,
    onClearCopyWearError: () -> Unit = {},
    onCopyWearError: (String) -> Unit = {},
    onShowAddItemDialog: () -> Unit = {},
    onEditScript: (TaskInventoryItem) -> Unit = {},
    onViewNotecard: (TaskInventoryItem) -> Unit = {},
    onRequestDeleteItem: (TaskInventoryItem) -> Unit = {},
    onOpenBulkContentPermissions: (() -> Unit)? = null,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    onCopyTaskItemToInventory: (suspend (SimObject, TaskInventoryItem) -> TaskItemCopyResult)? = null,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val objId = selectedObject.fullId
    val canMutate = isConnected
    val supportsLiveScripts = backend.supportsLiveScriptExecution
    val supportsServerInventory = backend.supportsServerInventory
    val activeGroupId = if (host != null) {
        host.session.activeGroupId.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val selfId = backend.selfId ?: host?.session?.selfId ?: UUID(0L, 0L)
    val isOfflineLocked = !backend.isLiveSession && backend.isObjectLocked(selectedObject.localId)
    val canModify =
        remember(backend.isLiveSession, inspectInfo, selfId, activeGroupId, isOfflineLocked, rlvaAllowsEdit) {
            if (!backend.isLiveSession) {
                !isOfflineLocked
            } else {
                rlvaAllowsEdit && ObjectPermissionsLogic.canModifyObject(inspectInfo, selfId, activeGroupId)
            }
        }
    val canMutateContents = if (!backend.isLiveSession) {
        canMutate && !isOfflineLocked
    } else {
        rlvaAllowsEdit && canMutateTaskContents(canMutate, inspectInfo, selfId, activeGroupId)
    }
    val canControlLiveScripts = canMutateContents && supportsLiveScripts
    val readOnlyMsg = viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object.")
    val rlvaEditRestrictedMsg = viewerStringResource(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED)
    val lockedReadOnlyMsg = if (backend.isLiveSession && !rlvaAllowsEdit) rlvaEditRestrictedMsg else readOnlyMsg
    val disconnectedMsg = viewerStringResource("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected.")
    val boxName = inspectInfo?.name?.ifBlank { null } ?: viewerStringResource("world_object_fallback_name", "Object #%1\$d", selectedObject.localId)
    val scriptItems = remember(items) { items?.filter { it.isScript }.orEmpty() }
    var selectedPreset by remember(selectedObject.localId, objId) {
        mutableStateOf(BoxPermissionPreset.COPY_NO_TRANSFER)
    }
    var preflightExpanded by remember(selectedObject.localId, objId) {
        mutableStateOf(true)
    }
    var pendingPermissionFixes by remember(selectedObject.localId, objId) {
        mutableStateOf<BoxPreflightAuditReport?>(null)
    }
    val permissionAgentId = backend.selfId
    val auditReport = remember(inspectInfo, items, selectedPreset, permissionAgentId, activeGroupId) {
        if (items == null) {
            null
        } else {
            BoxPreflightAuditor.audit(
                inspectInfo = inspectInfo,
                items = items,
                preset = selectedPreset,
                agentId = permissionAgentId,
                activeGroupId = activeGroupId,
            )
        }
    }
    val auditByItemId = remember(auditReport) {
        auditReport?.itemResults?.associateBy { it.item.itemId }.orEmpty()
    }
    val canFixPermissions = backend.isLiveSession && canMutateContents && objId != null && loadState is TaskInventoryLoadState.Loaded
    var pendingBulkScriptAction by remember(selectedObject.localId) {
        mutableStateOf<BulkScriptAction?>(null)
    }
    var showRecompileSheet by remember(selectedObject.localId) {
        mutableStateOf(false)
    }
    var activeCopyItemIds by remember(selectedObject.localId, objId) {
        mutableStateOf(emptySet<UUID>())
    }
    var pendingNoCopyToInventoryItem by remember(selectedObject.localId, objId) {
        mutableStateOf<TaskInventoryItem?>(null)
    }
    fun launchTaskItemCopy(item: TaskInventoryItem) {
        if (host == null) return
        if (item.itemId in activeCopyItemIds) return
        if (!backend.canMutate) {
            onStatus(disconnectedMsg, true)
            return
        }
        activeCopyItemIds = activeCopyItemIds + item.itemId
        val _ = scope.launch {
            try {
                val copyResult = runCatching {
                    if (onCopyTaskItemToInventory != null) {
                        onCopyTaskItemToInventory(selectedObject, item)
                    } else {
                        host.copyTaskItemToInventory(selectedObject, item)
                    }
                }
                val err = copyResult.exceptionOrNull()
                if (err is CancellationException) throw err
                if (err != null) {
                    onStatus(
                        if (err is IllegalStateException && !backend.canMutate) {
                            disconnectedMsg
                        } else {
                            err.toUserFacingError(
                                context = context,
                                fallbackMessage = resources.getString(BuildStudioR.string.world_build_studio_copy_to_inventory_failed, item.name),
                                logTag = "BuildStudioContents",
                            )
                        },
                        true,
                    )
                } else {
                    handleTaskItemCopyOutcome(
                        outcome = copyResult.getOrThrow(),
                        itemName = item.name,
                        context = context,
                        onStatus = onStatus,
                    )
                }
            } finally {
                activeCopyItemIds = activeCopyItemIds - item.itemId
            }
        }
    }
    val runningLabel = stringResource(BuildStudioR.string.world_build_studio_script_status_running)
    val stoppedLabel = stringResource(BuildStudioR.string.world_build_studio_script_status_stopped)
    val checkingLabel = stringResource(BuildStudioR.string.world_build_studio_script_status_checking)
    val unknownLabel = stringResource(BuildStudioR.string.world_build_studio_script_status_unknown)
    val checkingContentDesc = stringResource(BuildStudioR.string.world_build_studio_script_status_checking_cd)
    val unknownContentDesc = stringResource(BuildStudioR.string.world_build_studio_script_status_unknown_cd)
    val runScriptContentDesc = stringResource(BuildStudioR.string.world_build_studio_script_run)
    val stopScriptContentDesc = stringResource(BuildStudioR.string.world_build_studio_script_stop)
    val resetScriptContentDesc = stringResource(BuildStudioR.string.world_build_studio_script_reset)

    val contentsExpanded = sectionState.isExpanded(BuildStudioSectionIds.CONTENTS_INVENTORY)
    val contentsCount = BuildStudioSectionBadges.contentsItemCount(items)
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_object_contents_count, items?.size?.toString() ?: "…"),
        expanded = contentsExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.CONTENTS_INVENTORY) },
        activeCount = if (!contentsExpanded) contentsCount else 0,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.CONTENTS_INVENTORY),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.CONTENTS_INVENTORY)),
        headerAccessory = {
            ThemedIconButton(
                enabled = canMutate && backend.isLiveSession,
                onClick = {
                    val _ = backend.requestTaskInventory(selectedObject.localId) { onStatus(it, true) }
                },
                modifier =
                Modifier
                    .defaultMinSize(
                        minWidth = 48.dp,
                        minHeight = 48.dp,
                    ).testTag("contents_refresh"),
            ) {
                Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(BuildStudioR.string.world_build_refresh_contents_cd))
            }
        },
    ) {
        if (!canModify) {
            LinkpointInlineStatusBanner(
                feedback = AsyncActionFeedback.Error(lockedReadOnlyMsg),
                onDismiss = null,
                testTag = "contents_read_only_banner",
                embeddedInAccordion = true,
            )
        }
        if (!supportsLiveScripts) {
            Text(
                text = stringResource(BuildStudioR.string.offline_build_error_script_execution_unsupported),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("contents_offline_notice"),
            )
        }
        BuildStudioContentsCreateActionBar(
            backend = backend,
            selectedObject = selectedObject,
            canModify = canModify,
            canMutateContents = canMutateContents,
            supportsServerInventory = supportsServerInventory,
            rlvaAllowsViewNote = rlvaAllowsViewNote,
            rlvaAllowsViewScript = rlvaAllowsViewScript,
            readOnlyMsg = readOnlyMsg,
            onShowAddItemDialog = onShowAddItemDialog,
            onStatus = onStatus,
        )
        if (scriptItems.isNotEmpty() && objId != null) {
            BuildStudioScriptsStrip(
                backend = backend,
                objId = objId,
                boxName = boxName,
                scriptItems = scriptItems,
                host = host,
                canModify = canModify,
                canMutate = canMutate,
                canControlLiveScripts = canControlLiveScripts,
                rlvaAllowsEdit = rlvaAllowsEdit,
                rlvaAllowsViewScript = rlvaAllowsViewScript,
                readOnlyMsg = readOnlyMsg,
                rlvaEditRestrictedMsg = rlvaEditRestrictedMsg,
                lockedReadOnlyMsg = lockedReadOnlyMsg,
                disconnectedMsg = disconnectedMsg,
                onRequestBulkAction = { pendingBulkScriptAction = it },
                onRequestRecompileSheet = { showRecompileSheet = true },
                onStatus = onStatus,
            )
        }
        if (!items.isNullOrEmpty() && supportsServerInventory && host != null) {
            BuildStudioBulkUnpackActions(
                backend = backend,
                selectedObject = selectedObject,
                inspectInfo = inspectInfo,
                items = items,
                selfId = selfId,
                activeGroupId = activeGroupId,
                host = host,
                boxName = boxName,
                canMutate = canMutate,
                copyingContents = copyingContents,
                disconnectedMsg = disconnectedMsg,
                onClearCopyWearError = onClearCopyWearError,
                onCopyWearError = onCopyWearError,
                onStatus = onStatus,
            )
        }
        if (copyWearFeedback is AsyncActionFeedback.Running) {
            val copyingContentsLabel = viewerStringResource("world_build_studio_copying_contents", "Copying contents to inventory…")
            val runningLabelText = copyWearFeedback.label
                ?.takeIf { it.isNotBlank() }
                ?: copyingContentsLabel
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = runningLabelText,
                modifier = Modifier.testTag("contents_copying_indicator"),
            )
        } else {
            LinkpointInlineStatusBanner(
                feedback = copyWearFeedback,
                onDismiss = {
                    onClearCopyWearError()
                    host?.dismissUnpackProgress()
                },
                testTag = "contents_copy_wear_feedback",
                embeddedInAccordion = true,
            )
        }
        if (auditReport != null && loadState !is TaskInventoryLoadState.Failed) {
            BuildStudioPreflightSummaryStrip(
                report = auditReport,
                expanded = preflightExpanded,
                onToggleExpanded = { preflightExpanded = !preflightExpanded },
                onSelectPreset = { selectedPreset = it },
                canFixPermissions = canFixPermissions,
                onRequestFixAll = { pendingPermissionFixes = auditReport },
                onOpenBulkContentPermissions = onOpenBulkContentPermissions,
            )
        }
        when {
            loadState is TaskInventoryLoadState.Failed -> {
                ThemedInlineStatusBanner(
                    message = loadState.reason,
                    tone = StatusBadgeTone.ERROR,
                    icon = LinkpointIcons.Status.ErrorOutline,
                    modifier = Modifier.testTag("contents_error_banner"),
                    trailingAction = {
                        ThemedButton(
                            enabled = isConnected && backend.isLiveSession,
                            onClick = {
                                val _ = backend.requestTaskInventory(selectedObject.localId) { onStatus(it, true) }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("contents_retry"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(viewerStringResource("action_retry", "Retry"))
                        }
                    },
                )
            }

            items == null -> {
                Text(
                    viewerStringResource("world_build_studio_loading_object_contents_from_simulator", "Loading object contents from simulator…"),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }

            items.isEmpty() -> {
                Text(
                    stringResource(BuildStudioR.string.world_build_studio_object_contains_no_items),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }

            else -> {
                val badgeMLabel = stringResource(BuildStudioR.string.world_build_studio_preflight_badge_m)
                val badgeCLabel = stringResource(BuildStudioR.string.world_build_studio_preflight_badge_c)
                val badgeTLabel = stringResource(BuildStudioR.string.world_build_studio_preflight_badge_t)
                val permModifyLabel = viewerStringResource("inventory_properties_perm_modify", "Modify")
                val permCopyLabel = viewerStringResource("inventory_properties_perm_copy", "Copy")
                val permTransferLabel = viewerStringResource("inventory_properties_perm_transfer", "Transfer")
                val permNoneLabel = viewerStringResource("world_object_perm_none", "None")
                val leakTagLabel = stringResource(BuildStudioR.string.world_build_studio_preflight_item_leak_tag)
                val mismatchTagLabel = stringResource(BuildStudioR.string.world_build_studio_preflight_item_mismatch_tag)
                val readOnlyTagLabel = stringResource(BuildStudioR.string.world_build_studio_preflight_item_read_only_tag)
                val fixItemLabel = stringResource(BuildStudioR.string.world_build_studio_preflight_fix_item)
                for (item in items) {
                    BuildStudioContentsItemRow(
                        item = item,
                        backend = backend,
                        selectedObject = selectedObject,
                        objId = objId,
                        inspectInfo = inspectInfo,
                        selfId = selfId,
                        activeGroupId = activeGroupId,
                        host = host,
                        runStatus = if (item.isScript) scriptStatusMap[objId to item.itemId] else null,
                        itemAudit = auditByItemId[item.itemId],
                        canModify = canModify,
                        canMutate = canMutate,
                        canMutateContents = canMutateContents,
                        canControlLiveScripts = canControlLiveScripts,
                        canFixPermissions = canFixPermissions,
                        supportsLiveScripts = supportsLiveScripts,
                        supportsServerInventory = supportsServerInventory,
                        isOfflineLocked = isOfflineLocked,
                        rlvaAllowsViewNote = rlvaAllowsViewNote,
                        rlvaAllowsViewScript = rlvaAllowsViewScript,
                        isCopyingItem = item.itemId in activeCopyItemIds,
                        readOnlyMsg = readOnlyMsg,
                        disconnectedMsg = disconnectedMsg,
                        runningLabel = runningLabel,
                        stoppedLabel = stoppedLabel,
                        checkingLabel = checkingLabel,
                        unknownLabel = unknownLabel,
                        checkingContentDesc = checkingContentDesc,
                        unknownContentDesc = unknownContentDesc,
                        runScriptContentDesc = runScriptContentDesc,
                        stopScriptContentDesc = stopScriptContentDesc,
                        resetScriptContentDesc = resetScriptContentDesc,
                        badgeMLabel = badgeMLabel,
                        badgeCLabel = badgeCLabel,
                        badgeTLabel = badgeTLabel,
                        permModifyLabel = permModifyLabel,
                        permCopyLabel = permCopyLabel,
                        permTransferLabel = permTransferLabel,
                        permNoneLabel = permNoneLabel,
                        leakTagLabel = leakTagLabel,
                        mismatchTagLabel = mismatchTagLabel,
                        readOnlyTagLabel = readOnlyTagLabel,
                        fixItemLabel = fixItemLabel,
                        onEditScript = onEditScript,
                        onViewNotecard = onViewNotecard,
                        onRequestNoCopyMove = { pendingNoCopyToInventoryItem = it },
                        onLaunchTaskItemCopy = ::launchTaskItemCopy,
                        onRequestDeleteItem = onRequestDeleteItem,
                        onStatus = onStatus,
                    )
                }
            }
        }
    }

    val noCopyMoveItem = pendingNoCopyToInventoryItem
    if (noCopyMoveItem != null && supportsServerInventory && host != null) {
        ConfirmDestructiveDialog(
            title = stringResource(BuildStudioR.string.world_build_studio_move_no_copy_title),
            message = stringResource(BuildStudioR.string.world_build_studio_move_to_inventory_no_copy_body, noCopyMoveItem.name),
            confirmLabel = stringResource(BuildStudioR.string.world_build_studio_move_to_inventory_no_copy_confirm),
            onConfirm = {
                pendingNoCopyToInventoryItem = null
                launchTaskItemCopy(noCopyMoveItem)
            },
            onDismiss = { pendingNoCopyToInventoryItem = null },
            confirmTestTag = "contents_move_to_inventory_no_copy_confirm",
            dismissTestTag = "contents_move_to_inventory_no_copy_dismiss",
        )
    }

    val pendingFixReport = pendingPermissionFixes
    if (pendingFixReport != null && objId != null && pendingFixReport.fixableItems.isNotEmpty()) {
        BuildStudioPreflightFixAllDialog(
            pendingFixReport = pendingFixReport,
            auditReport = auditReport,
            selectedObject = selectedObject,
            objId = objId,
            boxName = boxName,
            canFixPermissions = canFixPermissions,
            canModify = canModify,
            readOnlyMsg = readOnlyMsg,
            disconnectedMsg = disconnectedMsg,
            backend = backend,
            onDismiss = { pendingPermissionFixes = null },
            onStatus = onStatus,
        )
    }

    BuildStudioBulkScriptConfirmDialog(
        pendingBulkScriptAction = pendingBulkScriptAction,
        onPendingBulkScriptActionChange = { pendingBulkScriptAction = it },
        scriptItems = scriptItems,
        objId = objId,
        boxName = boxName,
        canModify = canModify,
        readOnlyMsg = lockedReadOnlyMsg,
        backend = backend,
        onStatus = onStatus,
    )
    if (showRecompileSheet && scriptItems.isNotEmpty() && objId != null && host != null) {
        BuildStudioBulkScriptRecompileSheet(
            scriptItems = scriptItems,
            objId = objId,
            boxName = boxName,
            session = host.session,
            isConnected = canMutate,
            disconnectedMsg = disconnectedMsg,
            onStatus = onStatus,
            onDismiss = { showRecompileSheet = false },
        )
    }
}

@Composable
private fun BuildStudioContentsCreateActionBar(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    canModify: Boolean,
    canMutateContents: Boolean,
    supportsServerInventory: Boolean,
    rlvaAllowsViewNote: Boolean,
    rlvaAllowsViewScript: Boolean,
    readOnlyMsg: String,
    onShowAddItemDialog: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val resources = context.resources
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedButton(
            enabled = canMutateContents,
            onClick = {
                if (!canModify) {
                    onStatus(readOnlyMsg, true)
                } else {
                    try {
                        if (backend.createTaskScript(selectedObject.localId) { onStatus(it, true) }) {
                            onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_created_new_script), false)
                        }
                    } catch (e: IllegalArgumentException) {
                        onStatus(
                            e.toUserFacingError(
                                context = context,
                                fallbackMessage = readOnlyMsg,
                                logTag = "BuildStudioContents",
                            ),
                            true,
                        )
                    }
                }
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_new_script"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(
                LinkpointIcons.Action.Add,
                contentDescription = null,
                modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
            )
            Text(stringResource(BuildStudioR.string.world_build_studio_new_script))
        }
        ThemedButton(
            enabled = canMutateContents && supportsServerInventory,
            onClick = onShowAddItemDialog,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_add_item"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(
                LinkpointIcons.Inventory.Object,
                contentDescription = null,
                modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
            )
            Text(stringResource(BuildStudioR.string.world_build_studio_add_item))
        }
    }
    if (!rlvaAllowsViewNote) {
        Text(
            text = viewerStringResource("core_notice_rlva_viewnote_restricted", "Viewing or editing notecards is blocked by RLVa restrictions."),
            style = MaterialTheme.typography.labelMedium,
            color = cs.error,
            modifier = Modifier.fillMaxWidth().testTag("contents_rlva_viewnote_restricted_banner"),
        )
    }
    if (!rlvaAllowsViewScript) {
        Text(
            text = viewerStringResource("core_notice_rlva_viewscript_restricted", "Viewing or editing scripts is blocked by RLVa restrictions."),
            style = MaterialTheme.typography.labelMedium,
            color = cs.error,
            modifier = Modifier.fillMaxWidth().testTag("contents_rlva_viewscript_restricted_banner"),
        )
    }
}

@Composable
private fun BuildStudioScriptsStrip(
    backend: BuildMutationBackend,
    objId: UUID,
    boxName: String,
    scriptItems: List<TaskInventoryItem>,
    host: ViewerHost?,
    canModify: Boolean,
    canMutate: Boolean,
    canControlLiveScripts: Boolean,
    rlvaAllowsEdit: Boolean,
    rlvaAllowsViewScript: Boolean,
    readOnlyMsg: String,
    rlvaEditRestrictedMsg: String,
    lockedReadOnlyMsg: String,
    disconnectedMsg: String,
    onRequestBulkAction: (BulkScriptAction) -> Unit,
    onRequestRecompileSheet: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val resources = context.resources
    val runAllStatusMsg = viewerPluralStringResource(
        "world_build_studio_scripts_run_all_status",
        "Started %1\$d script in %2\$s",
        "Started %1\$d scripts in %2\$s",
        scriptItems.size,
        scriptItems.size,
        boxName,
    )
    ThemedAccordionBodyContainer(
        containerColor = cs.surfaceContainerLow,
        boxedContentPadding = PaddingValues(
            horizontal = LocalLinkpointDensity.current.listSpacing,
            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
        ),
        modifier = Modifier.fillMaxWidth().testTag("contents_scripts_strip"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_scripts_section_title, scriptItems.size),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
            )
            if (backend.isLiveSession && !rlvaAllowsEdit) {
                Text(
                    text = rlvaEditRestrictedMsg,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier.testTag("contents_scripts_rlva_locked_notice"),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    enabled = canControlLiveScripts,
                    onClick = { onRequestBulkAction(BulkScriptAction.RESET_ALL) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_scripts_reset_all"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(
                        LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
                    )
                    Text(viewerStringResource("world_build_studio_scripts_reset_all", "Reset All"))
                }
                ThemedButton(
                    enabled = canControlLiveScripts,
                    onClick = {
                        if (!canModify) {
                            onStatus(readOnlyMsg, true)
                        } else {
                            try {
                                var failureMessage: String? = null
                                for (script in scriptItems) {
                                    val ok = backend.setScriptRunning(objId, script.itemId, running = true) {
                                        failureMessage = it
                                    }
                                    if (!ok) {
                                        if (failureMessage == null) failureMessage = lockedReadOnlyMsg
                                        break
                                    }
                                }
                                val err = failureMessage
                                if (err != null) {
                                    onStatus(err, true)
                                } else {
                                    onStatus(runAllStatusMsg, false)
                                }
                            } catch (e: IllegalArgumentException) {
                                onStatus(
                                    e.toUserFacingError(
                                        context = context,
                                        fallbackMessage = readOnlyMsg,
                                        logTag = "BuildStudioContents",
                                    ),
                                    true,
                                )
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_scripts_run_all"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(
                        LinkpointIcons.Media.Play,
                        contentDescription = null,
                        modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
                    )
                    Text(stringResource(BuildStudioR.string.world_build_studio_scripts_run_all))
                }
                ThemedButton(
                    enabled = canControlLiveScripts,
                    onClick = { onRequestBulkAction(BulkScriptAction.STOP_ALL) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_scripts_stop_all"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(
                        LinkpointIcons.Media.Stop,
                        contentDescription = null,
                        modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
                    )
                    Text(stringResource(BuildStudioR.string.world_build_studio_scripts_stop_all))
                }
                ThemedButton(
                    enabled = canControlLiveScripts && rlvaAllowsViewScript && host != null,
                    onClick = {
                        if (!rlvaAllowsViewScript) {
                            onStatus(resources.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_viewscript_restricted", "Viewing or editing scripts is blocked by RLVa restrictions.")), true)
                        } else if (!canModify) {
                            onStatus(readOnlyMsg, true)
                        } else if (!canMutate) {
                            onStatus(disconnectedMsg, true)
                        } else {
                            onRequestRecompileSheet()
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_scripts_recompile_all"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(
                        LinkpointIcons.Inventory.LslScript,
                        contentDescription = null,
                        modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
                    )
                    Text(stringResource(BuildStudioR.string.world_build_studio_scripts_recompile_all))
                }
            }
        }
    }
}

@Composable
private fun BuildStudioBulkUnpackActions(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    items: List<TaskInventoryItem>,
    selfId: UUID,
    activeGroupId: UUID?,
    host: ViewerHost,
    boxName: String,
    canMutate: Boolean,
    copyingContents: Boolean,
    disconnectedMsg: String,
    onClearCopyWearError: () -> Unit,
    onCopyWearError: (String) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    val bulkUnpackEligibility =
        remember(inspectInfo, selectedObject.ownerId, items, selfId, activeGroupId) {
            ObjectPermissionsLogic.evaluateBulkUnpackEligibility(
                objectProperties = inspectInfo,
                objectOwnerId = selectedObject.ownerId,
                items = items,
                agentId = selfId,
                activeGroupId = activeGroupId,
            )
        }
    val canBulkCopyContents = canMutate && !copyingContents && bulkUnpackEligibility.hasEligibleItems
    val eligibleCopyCount = bulkUnpackEligibility.eligibleItems.size
    val movableCopyCount = bulkUnpackEligibility.movableCount
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedButton(
            enabled = canBulkCopyContents,
            onClick = {
                onClearCopyWearError()
                if (!backend.canMutate) {
                    onCopyWearError(disconnectedMsg)
                    onStatus(disconnectedMsg, true)
                } else {
                    host.unpackRezzedObject(selectedObject, boxName, alsoWear = false)
                    onStatus(
                        formatBuildStudioBulkUnpackStatus(
                            resources = resources,
                            eligibleCount = eligibleCopyCount,
                            movableCount = movableCopyCount,
                            alsoWear = false,
                        ),
                        false,
                    )
                }
            },
            modifier =
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("contents_copy_to_inventory"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(viewerStringResource("world_build_studio_copy_all_to_inventory", "Copy All to Inventory"))
        }
        ThemedButton(
            enabled = canBulkCopyContents,
            onClick = {
                onClearCopyWearError()
                if (!backend.canMutate) {
                    onCopyWearError(disconnectedMsg)
                    onStatus(disconnectedMsg, true)
                } else {
                    host.unpackRezzedObject(selectedObject, boxName, alsoWear = true)
                    onStatus(
                        formatBuildStudioBulkUnpackStatus(
                            resources = resources,
                            eligibleCount = eligibleCopyCount,
                            movableCount = movableCopyCount,
                            alsoWear = true,
                        ),
                        false,
                    )
                }
            },
            modifier =
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("contents_copy_and_wear"),
        ) {
            Text(stringResource(BuildStudioR.string.world_build_studio_copy_and_wear))
        }
        ThemedButton(
            enabled = canBulkCopyContents,
            onClick = {
                onClearCopyWearError()
                if (!backend.canMutate) {
                    onCopyWearError(disconnectedMsg)
                    onStatus(disconnectedMsg, true)
                } else {
                    host.unpackRezzedObject(selectedObject, boxName, alsoWear = true, tryOn = true)
                    onStatus(
                        formatBuildStudioBulkUnpackStatus(
                            resources = resources,
                            eligibleCount = eligibleCopyCount,
                            movableCount = movableCopyCount,
                            alsoWear = true,
                        ),
                        false,
                    )
                }
            },
            modifier =
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("contents_copy_and_try_on"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(BuildStudioR.string.try_on_action_copy_and_try_on))
        }
    }
}

@Composable
private fun BuildStudioContentsItemRow(
    item: TaskInventoryItem,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    objId: UUID?,
    inspectInfo: ObjectInspectInfo?,
    selfId: UUID,
    activeGroupId: UUID?,
    host: ViewerHost?,
    runStatus: ScriptRunStatus?,
    itemAudit: BoxItemAuditResult?,
    canModify: Boolean,
    canMutate: Boolean,
    canMutateContents: Boolean,
    canControlLiveScripts: Boolean,
    canFixPermissions: Boolean,
    supportsLiveScripts: Boolean,
    supportsServerInventory: Boolean,
    isOfflineLocked: Boolean,
    rlvaAllowsViewNote: Boolean,
    rlvaAllowsViewScript: Boolean,
    isCopyingItem: Boolean,
    readOnlyMsg: String,
    disconnectedMsg: String,
    runningLabel: String,
    stoppedLabel: String,
    checkingLabel: String,
    unknownLabel: String,
    checkingContentDesc: String,
    unknownContentDesc: String,
    runScriptContentDesc: String,
    stopScriptContentDesc: String,
    resetScriptContentDesc: String,
    badgeMLabel: String,
    badgeCLabel: String,
    badgeTLabel: String,
    permModifyLabel: String,
    permCopyLabel: String,
    permTransferLabel: String,
    permNoneLabel: String,
    leakTagLabel: String,
    mismatchTagLabel: String,
    readOnlyTagLabel: String,
    fixItemLabel: String,
    onEditScript: (TaskInventoryItem) -> Unit,
    onViewNotecard: (TaskInventoryItem) -> Unit,
    onRequestNoCopyMove: (TaskInventoryItem) -> Unit,
    onLaunchTaskItemCopy: (TaskInventoryItem) -> Unit,
    onRequestDeleteItem: (TaskInventoryItem) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val localizedTypeLabel = InventoryActionLogic.assetTypeLabel(item.assetType, context)
    val scriptStartedMsg = if (item.isScript) {
        stringResource(BuildStudioR.string.world_build_studio_script_started_status, item.name)
    } else {
        ""
    }
    val scriptStoppedMsg = if (item.isScript) {
        stringResource(BuildStudioR.string.world_build_studio_script_stopped_status, item.name)
    } else {
        ""
    }
    val scriptResetMsg = if (item.isScript) {
        stringResource(BuildStudioR.string.world_build_studio_script_reset_status, item.name)
    } else {
        ""
    }
    val fixItemStatusMsg = viewerStringResource("world_build_studio_preflight_fix_item_status", "Requested next-owner permission update for %1\$s; verify after contents refresh.", item.name)
    val nextOwnerSummary = buildList {
        if (itemAudit?.nextOwnerModify == true) add(permModifyLabel)
        if (itemAudit?.nextOwnerCopy == true) add(permCopyLabel)
        if (itemAudit?.nextOwnerTransfer == true) add(permTransferLabel)
    }.ifEmpty { listOf(permNoneLabel) }.joinToString(", ")
    val nextOwnerCd = stringResource(BuildStudioR.string.world_build_studio_preflight_next_owner_cd, nextOwnerSummary)
    ThemedAccordionBodyContainer(
        containerColor = if (itemAudit?.hasCopyTransferLeak == true) cs.errorContainer else cs.surfaceContainerLow,
        shape = LocalLinkpointLook.current.tileShape,
        boxedContentPadding = PaddingValues(
            horizontal = LocalLinkpointDensity.current.listSpacing,
            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
        ),
        modifier = Modifier.fillMaxWidth().testTag("contents_item_row_${item.itemId}"),
    ) { contentPadding ->
        val frostedCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector =
                    if (item.isScript) {
                        LinkpointIcons.Inventory.LslScript
                    } else {
                        LinkpointIcons.Inventory.Notecard
                    },
                    contentDescription = localizedTypeLabel,
                    tint = if (item.isScript) frostedCs.primary else frostedCs.onSurfaceVariant,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val runSuffix = when {
                        !item.isScript -> ""
                        !supportsLiveScripts -> " · $unknownLabel"
                        runStatus == null -> " · " + if (canMutate) checkingLabel else unknownLabel
                        else -> " · " + if (runStatus.running) runningLabel else stoppedLabel
                    }
                    Text(
                        "$localizedTypeLabel$runSuffix",
                        style = MaterialTheme.typography.labelSmall,
                        color = frostedCs.onSurfaceVariant,
                    )
                }
            }
            if (itemAudit != null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    NextOwnerPermissionBadges(
                        itemId = item.itemId,
                        itemAudit = itemAudit,
                        badgeMLabel = badgeMLabel,
                        badgeCLabel = badgeCLabel,
                        badgeTLabel = badgeTLabel,
                        contentDescriptionText = nextOwnerCd,
                    )
                    if (itemAudit.hasCopyTransferLeak) {
                        PreflightInlineTag(
                            label = leakTagLabel,
                            containerColor = frostedCs.error,
                            contentColor = frostedCs.onError,
                            testTag = "contents_item_leak_${item.itemId}",
                        )
                    } else if (!itemAudit.matchesPreset) {
                        PreflightInlineTag(
                            label = mismatchTagLabel,
                            containerColor = frostedCs.secondaryContainer,
                            contentColor = frostedCs.onSecondaryContainer,
                            testTag = "contents_item_mismatch_${item.itemId}",
                        )
                    }
                    if (!itemAudit.canModifyItem) {
                        PreflightInlineTag(
                            label = readOnlyTagLabel,
                            containerColor = frostedCs.surfaceContainerHigh,
                            contentColor = frostedCs.onSurfaceVariant,
                            testTag = "contents_item_readonly_${item.itemId}",
                        )
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                if (itemAudit != null && !itemAudit.matchesPreset) {
                    ThemedButton(
                        enabled = canFixPermissions && itemAudit.isFixable,
                        onClick = {
                            val targetObjId = objId ?: return@ThemedButton
                            try {
                                if (backend.updateTaskInventoryItemPermissions(
                                        localId = selectedObject.localId,
                                        objectId = targetObjId,
                                        item = item,
                                        desiredNextOwnerMask = itemAudit.sanitizedFixMask,
                                        onError = { onStatus(it, true) },
                                    )
                                ) {
                                    onStatus(fixItemStatusMsg, false)
                                }
                            } catch (e: IllegalArgumentException) {
                                onStatus(
                                    e.toUserFacingError(
                                        context = context,
                                        fallbackMessage = readOnlyMsg,
                                        logTag = "BuildStudioContents",
                                    ),
                                    true,
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("contents_item_fix_${item.itemId}"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(fixItemLabel)
                    }
                }
                if (item.isScript) {
                    val isStatusKnown = runStatus != null
                    val isScriptRunning = runStatus?.running == true
                    val canEditScript = if (!backend.isLiveSession) {
                        !isOfflineLocked
                    } else {
                        ObjectPermissionsLogic.canModifyTaskItem(
                            inspectInfo = inspectInfo,
                            item = item,
                            agentId = selfId,
                            activeGroupId = activeGroupId,
                        )
                    }
                    ThemedIconButton(
                        enabled = canControlLiveScripts && objId != null && isStatusKnown,
                        onClick = {
                            if (!isStatusKnown) return@ThemedIconButton
                            if (!canModify) {
                                onStatus(readOnlyMsg, true)
                                return@ThemedIconButton
                            }
                            val targetObjectId = objId ?: return@ThemedIconButton
                            val nextRunning = !isScriptRunning
                            try {
                                if (backend.setScriptRunning(targetObjectId, item.itemId, nextRunning) {
                                        onStatus(it, true)
                                    }
                                ) {
                                    onStatus(
                                        if (nextRunning) scriptStartedMsg else scriptStoppedMsg,
                                        false,
                                    )
                                }
                            } catch (e: IllegalArgumentException) {
                                onStatus(
                                    e.toUserFacingError(
                                        context = context,
                                        fallbackMessage = readOnlyMsg,
                                        logTag = "BuildStudioContents",
                                    ),
                                    true,
                                )
                            }
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(
                                minWidth = 48.dp,
                                minHeight = 48.dp,
                            ).testTag("contents_script_toggle_running"),
                    ) {
                        Icon(
                            imageVector = when {
                                !isStatusKnown -> LinkpointIcons.Status.HourglassEmpty
                                isScriptRunning -> LinkpointIcons.Media.Stop
                                else -> LinkpointIcons.Media.Play
                            },
                            contentDescription = when {
                                !isStatusKnown -> if (canMutate && supportsLiveScripts) checkingContentDesc else unknownContentDesc
                                isScriptRunning -> stopScriptContentDesc
                                else -> runScriptContentDesc
                            },
                            tint = when {
                                !isStatusKnown -> frostedCs.onSurfaceVariant
                                isScriptRunning -> frostedCs.error
                                else -> frostedCs.primary
                            },
                        )
                    }
                    ThemedIconButton(
                        enabled = canControlLiveScripts && objId != null,
                        onClick = {
                            if (!canModify) {
                                onStatus(readOnlyMsg, true)
                                return@ThemedIconButton
                            }
                            val targetObjectId = objId ?: return@ThemedIconButton
                            try {
                                if (backend.resetScript(targetObjectId, item.itemId) { onStatus(it, true) }) {
                                    onStatus(scriptResetMsg, false)
                                }
                            } catch (e: IllegalArgumentException) {
                                onStatus(
                                    e.toUserFacingError(
                                        context = context,
                                        fallbackMessage = readOnlyMsg,
                                        logTag = "BuildStudioContents",
                                    ),
                                    true,
                                )
                            }
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(
                                minWidth = 48.dp,
                                minHeight = 48.dp,
                            ).testTag("contents_script_reset"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = resetScriptContentDesc,
                            tint = frostedCs.primary,
                        )
                    }
                    ThemedButton(
                        enabled = if (!backend.isLiveSession) true else rlvaAllowsViewScript,
                        onClick = { onEditScript(item) },
                        modifier =
                        Modifier
                            .defaultMinSize(
                                minHeight = 48.dp,
                            ).testTag("contents_edit_script"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(
                            stringResource(
                                if (canEditScript) {
                                    ViewerResourceBridge.stringResByName("world_build_studio_edit", "Edit")
                                } else {
                                    ViewerResourceBridge.stringResByName("world_build_studio_inspect", "Inspect")
                                },
                            ),
                        )
                    }
                } else if (item.isNotecard) {
                    ThemedButton(
                        enabled = if (!backend.isLiveSession) true else rlvaAllowsViewNote,
                        onClick = { onViewNotecard(item) },
                        modifier =
                        Modifier
                            .defaultMinSize(
                                minHeight = 48.dp,
                            ).testTag("contents_read_notecard"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(BuildStudioR.string.world_build_studio_read)) }
                }
                if (supportsServerInventory && host != null) {
                    val isNoCopyItem = (item.ownerMask and ObjectPermissionsLogic.PERM_COPY) == 0L
                    ThemedIconButton(
                        enabled = canMutate && !isCopyingItem,
                        onClick = {
                            if (isCopyingItem) return@ThemedIconButton
                            if (!backend.canMutate) {
                                onStatus(disconnectedMsg, true)
                                return@ThemedIconButton
                            }
                            if (isNoCopyItem) {
                                onRequestNoCopyMove(item)
                            } else {
                                onLaunchTaskItemCopy(item)
                            }
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(
                                minWidth = 48.dp,
                                minHeight = 48.dp,
                            ).testTag("contents_copy_item"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Copy,
                            contentDescription = stringResource(
                                if (isNoCopyItem) {
                                    ViewerResourceBridge.stringResByName("world_build_move_to_inventory_cd", "Move item to inventory")
                                } else {
                                    ViewerResourceBridge.stringResByName("world_build_copy_to_inventory_cd", "Copy item to inventory")
                                },
                            ),
                            tint = frostedCs.primary,
                        )
                    }
                }
                ThemedIconButton(
                    enabled = canMutateContents,
                    onClick = { onRequestDeleteItem(item) },
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minWidth = 48.dp,
                            minHeight = 48.dp,
                        ).testTag("contents_delete_item"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Trash,
                        contentDescription = stringResource(BuildStudioR.string.world_build_remove_item_cd),
                        tint = frostedCs.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildStudioPreflightFixAllDialog(
    pendingFixReport: BoxPreflightAuditReport,
    auditReport: BoxPreflightAuditReport?,
    selectedObject: SimObject,
    objId: UUID,
    boxName: String,
    canFixPermissions: Boolean,
    canModify: Boolean,
    readOnlyMsg: String,
    disconnectedMsg: String,
    backend: BuildMutationBackend,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val fixable = pendingFixReport.fixableItems
    val presetLabel = presetLabel(pendingFixReport.preset)
    val confirmMessage = viewerPluralStringResource(
        "world_build_studio_preflight_fix_all_confirm_message",
        "Update next-owner permissions on %1\$d eligible item in \"%2\$s\" to match %3\$s?",
        "Update next-owner permissions on %1\$d eligible items in \"%2\$s\" to match %3\$s?",
        fixable.size,
        fixable.size,
        boxName,
        presetLabel,
    )
    val successStatusMsg = viewerPluralStringResource(
        "world_build_studio_preflight_fix_all_status",
        "Requested next-owner permission update for %1\$d item in %2\$s; verify after contents refresh.",
        "Requested next-owner permission update for %1\$d items in %2\$s; verify after contents refresh.",
        fixable.size,
        fixable.size,
        boxName,
    )
    ConfirmDestructiveDialog(
        title = stringResource(BuildStudioR.string.world_build_studio_preflight_fix_all_confirm_title),
        message = confirmMessage,
        confirmLabel = stringResource(BuildStudioR.string.world_build_studio_preflight_fix_all),
        onConfirm = {
            onDismiss()
            if (auditReport == null || auditReport.preset != pendingFixReport.preset || auditReport.fixableItems != fixable) {
                onStatus(readOnlyMsg, true)
            } else if (!canFixPermissions) {
                onStatus(if (!canModify) readOnlyMsg else disconnectedMsg, true)
            } else {
                try {
                    var failureMessage: String? = null
                    for (entry in fixable) {
                        val ok = backend.updateTaskInventoryItemPermissions(
                            localId = selectedObject.localId,
                            objectId = objId,
                            item = entry.item,
                            desiredNextOwnerMask = entry.sanitizedFixMask,
                            onError = { failureMessage = it },
                        )
                        if (!ok) {
                            if (failureMessage == null) failureMessage = readOnlyMsg
                            break
                        }
                    }
                    val err = failureMessage
                    if (err != null) {
                        onStatus(err, true)
                    } else {
                        onStatus(successStatusMsg, false)
                    }
                } catch (e: IllegalArgumentException) {
                    onStatus(
                        e.toUserFacingError(
                            context = context,
                            fallbackMessage = readOnlyMsg,
                            logTag = "BuildStudioContents",
                        ),
                        true,
                    )
                }
            }
        },
        onDismiss = onDismiss,
        confirmTestTag = "contents_preflight_fix_all_confirm",
        dismissTestTag = "contents_preflight_fix_all_dismiss",
    )
}

@Composable
private fun BuildStudioBulkScriptConfirmDialog(
    pendingBulkScriptAction: BulkScriptAction?,
    onPendingBulkScriptActionChange: (BulkScriptAction?) -> Unit,
    scriptItems: List<TaskInventoryItem>,
    objId: UUID?,
    boxName: String,
    canModify: Boolean,
    readOnlyMsg: String,
    backend: BuildMutationBackend,
    onStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val bulkAction = pendingBulkScriptAction
    if (bulkAction != null && scriptItems.isNotEmpty() && objId != null) {
        val count = scriptItems.size
        val title = when (bulkAction) {
            BulkScriptAction.RESET_ALL -> stringResource(BuildStudioR.string.world_build_studio_scripts_reset_all_confirm_title)
            BulkScriptAction.STOP_ALL -> stringResource(BuildStudioR.string.world_build_studio_scripts_stop_all_confirm_title)
        }
        val message = when (bulkAction) {
            BulkScriptAction.RESET_ALL -> viewerPluralStringResource(
                "world_build_studio_scripts_reset_all_confirm_message",
                "Reset %1\$d script in %2\$s?",
                "Reset %1\$d scripts in %2\$s?",
                count,
                count,
                boxName,
            )

            BulkScriptAction.STOP_ALL -> viewerPluralStringResource(
                "world_build_studio_scripts_stop_all_confirm_message",
                "Stop %1\$d script in %2\$s?",
                "Stop %1\$d scripts in %2\$s?",
                count,
                count,
                boxName,
            )
        }
        val confirmLabel = when (bulkAction) {
            BulkScriptAction.RESET_ALL -> viewerStringResource("world_build_studio_scripts_reset_all", "Reset All")
            BulkScriptAction.STOP_ALL -> stringResource(BuildStudioR.string.world_build_studio_scripts_stop_all)
        }
        val statusMsg = when (bulkAction) {
            BulkScriptAction.RESET_ALL -> viewerPluralStringResource(
                "world_build_studio_scripts_reset_all_status",
                "Reset %1\$d script in %2\$s",
                "Reset %1\$d scripts in %2\$s",
                count,
                count,
                boxName,
            )

            BulkScriptAction.STOP_ALL -> viewerPluralStringResource(
                "world_build_studio_scripts_stop_all_status",
                "Stopped %1\$d script in %2\$s",
                "Stopped %1\$d scripts in %2\$s",
                count,
                count,
                boxName,
            )
        }
        ConfirmDestructiveDialog(
            title = title,
            message = message,
            confirmLabel = confirmLabel,
            onConfirm = {
                onPendingBulkScriptActionChange(null)
                if (!canModify) {
                    onStatus(readOnlyMsg, true)
                } else {
                    try {
                        var failureMessage: String? = null
                        for (script in scriptItems) {
                            val ok = when (bulkAction) {
                                BulkScriptAction.RESET_ALL -> backend.resetScript(objId, script.itemId) {
                                    failureMessage = it
                                }

                                BulkScriptAction.STOP_ALL -> backend.setScriptRunning(objId, script.itemId, running = false) {
                                    failureMessage = it
                                }
                            }
                            if (!ok) {
                                if (failureMessage == null) failureMessage = readOnlyMsg
                                break
                            }
                        }
                        val err = failureMessage
                        if (err != null) {
                            onStatus(err, true)
                        } else {
                            onStatus(statusMsg, false)
                        }
                    } catch (e: IllegalArgumentException) {
                        onStatus(
                            e.toUserFacingError(
                                context = context,
                                fallbackMessage = readOnlyMsg,
                                logTag = "BuildStudioContents",
                            ),
                            true,
                        )
                    }
                }
            },
            onDismiss = { onPendingBulkScriptActionChange(null) },
            confirmTestTag = "contents_scripts_confirm_action",
            dismissTestTag = "contents_scripts_dismiss_action",
        )
    }
}

fun formatBuildStudioBulkUnpackStatus(
    resources: Resources,
    eligibleCount: Int,
    movableCount: Int,
    alsoWear: Boolean,
): String {
    val actualMoved = movableCount.coerceAtMost(eligibleCount).coerceAtLeast(0)
    val copiedCount = (eligibleCount - actualMoved).coerceAtLeast(0)
    return when {
        actualMoved == 0 -> resources.getQuantityString(
            if (alsoWear) {
                ViewerResourceBridge.pluralResByName("world_build_studio_copying_wearing_items", "Copying & wearing %1\$d item…", "Copying & wearing %1\$d items…")
            } else {
                ViewerResourceBridge.pluralResByName("world_build_studio_copying_items", "Copying %1\$d item to Inventory…", "Copying %1\$d items to Inventory…")
            },
            eligibleCount,
            eligibleCount,
        )

        copiedCount == 0 -> resources.getQuantityString(
            if (alsoWear) {
                ViewerResourceBridge.pluralResByName("world_build_studio_moving_wearing_items", "Moving & wearing %1\$d item…", "Moving & wearing %1\$d items…")
            } else {
                ViewerResourceBridge.pluralResByName("world_build_studio_moving_items", "Moving %1\$d item to Inventory…", "Moving %1\$d items to Inventory…")
            },
            actualMoved,
            actualMoved,
        )

        else -> {
            val copiedPart = resources.getQuantityString(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT), copiedCount, copiedCount)
            val movedPart = resources.getQuantityString(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.UNPACK_ITEM_COUNT), actualMoved, actualMoved)
            resources.getString(
                if (alsoWear) {
                    BuildStudioR.string.world_build_studio_copying_moving_wearing_items
                } else {
                    ViewerResourceBridge.stringResByName("world_build_studio_copying_and_moving_items", "Copying %1\$s and moving %2\$s to Inventory…")
                },
                copiedPart,
                movedPart,
            )
        }
    }
}

fun handleTaskItemCopyOutcome(
    outcome: TaskItemCopyResult,
    itemName: String,
    context: Context,
    onStatus: (String, Boolean) -> Unit,
) {
    when (outcome) {
        is TaskItemCopyResult.Verified -> {
            val statusRes = if (outcome.wasMoved) {
                ViewerResourceBridge.stringResByName("world_build_studio_status_moved_to_inventory", "Moved %1\$s to Inventory")
            } else {
                ViewerResourceBridge.stringResByName("world_build_studio_status_copied_to_inventory", "Copied %1\$s to Inventory")
            }
            onStatus(context.getString(statusRes, itemName), false)
        }

        is TaskItemCopyResult.PermissionDenied -> {
            onStatus(outcome.reason.asString(context), true)
        }

        is TaskItemCopyResult.Unconfirmed -> {
            onStatus(outcome.reason.asString(context), true)
        }

        is TaskItemCopyResult.Error -> {
            onStatus(outcome.reason.asString(context), true)
        }
    }
}

@Composable
private fun BuildStudioPreflightSummaryStrip(
    report: BoxPreflightAuditReport,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectPreset: (BoxPermissionPreset) -> Unit,
    canFixPermissions: Boolean,
    onRequestFixAll: () -> Unit,
    onOpenBulkContentPermissions: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    val lookDensity = LocalLinkpointLook.current.densityTokens
    val statusText = if (report.isClean) {
        stringResource(BuildStudioR.string.world_build_studio_preflight_status_ready)
    } else {
        stringResource(BuildStudioR.string.world_build_studio_preflight_status_attention)
    }
    ThemedAccordionBodyContainer(
        containerColor = cs.surfaceContainerLow,
        boxedContentPadding = PaddingValues(
            horizontal = density.listSpacing,
            vertical = density.menuItemVerticalPadding,
        ),
        modifier = Modifier.fillMaxWidth().testTag("contents_preflight_strip"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                ) {
                    Icon(
                        imageVector = if (report.hasCriticalLeak) {
                            LinkpointIcons.Status.Warning
                        } else if (report.isClean) {
                            LinkpointIcons.Status.Confirm
                        } else {
                            LinkpointIcons.Status.SecurityAlert
                        },
                        contentDescription = null,
                        tint = when {
                            report.hasCriticalLeak -> contentCs.error
                            report.isClean -> lp.ok
                            else -> lp.warn
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_preflight_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = contentCs.onSurface,
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                report.hasCriticalLeak -> contentCs.error
                                report.isClean -> lp.ok
                                else -> contentCs.onSurfaceVariant
                            },
                            modifier = Modifier.testTag("contents_preflight_status"),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onToggleExpanded,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("contents_preflight_toggle"),
                ) {
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                        contentDescription = stringResource(
                            if (expanded) {
                                BuildStudioR.string.world_build_studio_preflight_collapse_cd
                            } else {
                                BuildStudioR.string.world_build_studio_preflight_expand_cd
                            },
                        ),
                    )
                }
            }
            if (expanded) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_preflight_preset_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                ) {
                    for (preset in BoxPermissionPreset.entries) {
                        ThemedChip(
                            onClick = { onSelectPreset(preset) },
                            selected = report.preset == preset,
                            label = { Text(presetLabel(preset)) },
                            modifier = Modifier.testTag(presetTestTag(preset)),
                        )
                    }
                }
                if (report.hasCriticalLeak) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_studio_preflight_leak_alert",
                            "Copy+Transfer leak detected on %1\$d item. Buyers could both copy and resell it.",
                            "Copy+Transfer leaks detected on %1\$d items. Buyers could both copy and resell them.",
                            report.leakCount,
                            report.leakCount,
                        ),
                        tone = StatusBadgeTone.ERROR,
                        icon = LinkpointIcons.Status.Warning,
                        modifier = Modifier.testTag("contents_preflight_leak_banner"),
                    )
                }
                if (report.packagingWarnings.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contents_preflight_packaging_warnings"),
                        verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    ) {
                        for (warning in report.packagingWarnings) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(packagingWarningTestTag(warning)),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Warning,
                                    contentDescription = null,
                                    tint = lp.warn,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = packagingWarningLabel(warning),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (report.mismatchCount > 0 || onOpenBulkContentPermissions != null) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    ) {
                        if (report.mismatchCount > 0) {
                            ThemedButton(
                                enabled = canFixPermissions && report.fixableItems.isNotEmpty(),
                                onClick = onRequestFixAll,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("contents_preflight_fix_all"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(BuildStudioR.string.world_build_studio_preflight_fix_all))
                            }
                        }
                        if (onOpenBulkContentPermissions != null) {
                            ThemedButton(
                                onClick = onOpenBulkContentPermissions,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("contents_preflight_bulk_perms"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_short))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NextOwnerPermissionBadges(
    itemId: UUID,
    itemAudit: BoxItemAuditResult,
    badgeMLabel: String,
    badgeCLabel: String,
    badgeTLabel: String,
    contentDescriptionText: String,
) {
    val cs = MaterialTheme.colorScheme
    val micro = LocalLinkpointLook.current.densityTokens.microSpacing
    Row(
        modifier = Modifier
            .semantics(mergeDescendants = true) {
                contentDescription = contentDescriptionText
            }
            .testTag("contents_item_perms_$itemId"),
        horizontalArrangement = Arrangement.spacedBy(micro),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionBitBadge(
            letter = badgeMLabel,
            granted = itemAudit.nextOwnerModify,
            isLeakBit = false,
            cs = cs,
        )
        PermissionBitBadge(
            letter = badgeCLabel,
            granted = itemAudit.nextOwnerCopy,
            isLeakBit = itemAudit.hasCopyTransferLeak,
            cs = cs,
        )
        PermissionBitBadge(
            letter = badgeTLabel,
            granted = itemAudit.nextOwnerTransfer,
            isLeakBit = itemAudit.hasCopyTransferLeak,
            cs = cs,
        )
    }
}

@Composable
private fun PermissionBitBadge(
    letter: String,
    granted: Boolean,
    isLeakBit: Boolean,
    cs: androidx.compose.material3.ColorScheme,
) {
    val bg = when {
        granted && isLeakBit -> cs.error
        granted -> cs.primaryContainer
        else -> cs.surfaceContainerHigh
    }
    val fg = when {
        granted && isLeakBit -> cs.onError
        granted -> cs.onPrimaryContainer
        else -> cs.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 22.dp, minHeight = 20.dp)
            .clip(LocalLinkpointLook.current.badgeShape)
            .background(bg)
            .padding(horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = letter,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (granted) FontWeight.Bold else FontWeight.Normal,
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PreflightInlineTag(
    label: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    testTag: String,
) {
    Box(
        modifier = Modifier
            .clip(LocalLinkpointLook.current.badgeShape)
            .background(containerColor)
            .padding(horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding, vertical = 2.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun presetLabel(preset: BoxPermissionPreset): String = when (preset) {
    BoxPermissionPreset.COPY_NO_TRANSFER -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_copy_no_trans)
    BoxPermissionPreset.MOD_COPY_NO_TRANSFER -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_mod_copy_no_trans)
    BoxPermissionPreset.NO_COPY_TRANSFER -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_no_copy_trans)
    BoxPermissionPreset.MOD_NO_COPY_TRANSFER -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_mod_no_copy_trans)
    BoxPermissionPreset.FULL_PERM -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_full_perm)
}

private fun presetTestTag(preset: BoxPermissionPreset): String = when (preset) {
    BoxPermissionPreset.COPY_NO_TRANSFER -> "contents_preflight_preset_copy_no_transfer"
    BoxPermissionPreset.MOD_COPY_NO_TRANSFER -> "contents_preflight_preset_mod_copy_no_transfer"
    BoxPermissionPreset.NO_COPY_TRANSFER -> "contents_preflight_preset_no_copy_transfer"
    BoxPermissionPreset.MOD_NO_COPY_TRANSFER -> "contents_preflight_preset_mod_no_copy_transfer"
    BoxPermissionPreset.FULL_PERM -> "contents_preflight_preset_full_perm"
}

@Composable
private fun packagingWarningLabel(warning: BoxPackagingWarning): String = when (warning) {
    BoxPackagingWarning.DEFAULT_OR_BLANK_NAME -> stringResource(BuildStudioR.string.world_build_studio_preflight_warning_default_name)
    BoxPackagingWarning.MISSING_UNPACKER_SCRIPT -> stringResource(BuildStudioR.string.world_build_studio_preflight_warning_missing_script)
    BoxPackagingWarning.MISSING_LANDMARK -> stringResource(BuildStudioR.string.world_build_studio_preflight_warning_missing_landmark)
    BoxPackagingWarning.MISSING_NOTECARD -> stringResource(BuildStudioR.string.world_build_studio_preflight_warning_missing_notecard)
}

private fun packagingWarningTestTag(warning: BoxPackagingWarning): String = when (warning) {
    BoxPackagingWarning.DEFAULT_OR_BLANK_NAME -> "contents_preflight_warning_default_name"
    BoxPackagingWarning.MISSING_UNPACKER_SCRIPT -> "contents_preflight_warning_missing_script"
    BoxPackagingWarning.MISSING_LANDMARK -> "contents_preflight_warning_missing_landmark"
    BoxPackagingWarning.MISSING_NOTECARD -> "contents_preflight_warning_missing_notecard"
}
