package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BoxPermissionPreset
import app.linkpoint.core.model.BoxPreflightAuditReport
import app.linkpoint.core.model.BoxPreflightAuditor
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.InteractionBlueprint
import app.linkpoint.core.scene.InteractionLslGenerator
import app.linkpoint.core.scene.InteractionRuleSpec
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TaskItemCopyResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

internal enum class BulkScriptAction {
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
    var showInteractionComposer by remember(selectedObject.localId, objId) {
        mutableStateOf(false)
    }
    var editingComposerTarget by remember(selectedObject.localId, objId) {
        mutableStateOf<Pair<TaskInventoryItem, InteractionRuleSpec>?>(null)
    }
    var composerSpecsByScriptKey by rememberDetectedComposerScripts(
        backend = backend,
        selectedLocalId = selectedObject.localId,
        objId = objId,
        scriptItems = scriptItems,
        rlvaAllowsViewScript = rlvaAllowsViewScript,
    )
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
            isConnected = isConnected,
            lockedReadOnlyMsg = lockedReadOnlyMsg,
            disconnectedMsg = disconnectedMsg,
            onShowAddItemDialog = onShowAddItemDialog,
            onOpenInteractionComposer = {
                editingComposerTarget = null
                showInteractionComposer = true
            },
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
                    val composerSpec = if (item.isScript) {
                        composerSpecsByScriptKey[item.itemId to item.assetId]
                    } else {
                        null
                    }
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
                        isComposerScript = composerSpec != null,
                        onEditInComposer = if (composerSpec != null) {
                            { targetItem ->
                                editingComposerTarget = targetItem to composerSpec
                                showInteractionComposer = true
                            }
                        } else {
                            null
                        },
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
        BuildStudioNoCopyMoveDialog(
            item = noCopyMoveItem,
            onConfirm = {
                pendingNoCopyToInventoryItem = null
                launchTaskItemCopy(noCopyMoveItem)
            },
            onDismiss = { pendingNoCopyToInventoryItem = null },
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

    BuildStudioContentsScriptOverlays(
        pendingBulkScriptAction = pendingBulkScriptAction,
        onPendingBulkScriptActionChange = { pendingBulkScriptAction = it },
        showRecompileSheet = showRecompileSheet,
        onDismissRecompileSheet = { showRecompileSheet = false },
        showInteractionComposer = showInteractionComposer,
        editingComposerTarget = editingComposerTarget,
        onDismissInteractionComposer = {
            showInteractionComposer = false
            editingComposerTarget = null
        },
        onOpenComposerInRawEditor = { deployedItem ->
            showInteractionComposer = false
            editingComposerTarget = null
            onEditScript(deployedItem)
        },
        onComposerDeployed = { savedItem, savedSpec ->
            composerSpecsByScriptKey = composerSpecsByScriptKey + ((savedItem.itemId to savedItem.assetId) to savedSpec)
        },
        backend = backend,
        selectedObject = selectedObject,
        objId = objId,
        boxName = boxName,
        items = items,
        scriptItems = scriptItems,
        canModify = canModify,
        canMutate = canMutate,
        isConnected = isConnected,
        rlvaAllowsViewScript = rlvaAllowsViewScript,
        lockedReadOnlyMsg = lockedReadOnlyMsg,
        disconnectedMsg = disconnectedMsg,
        host = host,
        onStatus = onStatus,
    )
}

@Composable
private fun BuildStudioContentsScriptOverlays(
    pendingBulkScriptAction: BulkScriptAction?,
    onPendingBulkScriptActionChange: (BulkScriptAction?) -> Unit,
    showRecompileSheet: Boolean,
    onDismissRecompileSheet: () -> Unit,
    showInteractionComposer: Boolean,
    editingComposerTarget: Pair<TaskInventoryItem, InteractionRuleSpec>?,
    onDismissInteractionComposer: () -> Unit,
    onOpenComposerInRawEditor: (TaskInventoryItem) -> Unit,
    onComposerDeployed: (TaskInventoryItem, InteractionRuleSpec) -> Unit,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    objId: UUID?,
    boxName: String,
    items: List<TaskInventoryItem>?,
    scriptItems: List<TaskInventoryItem>,
    canModify: Boolean,
    canMutate: Boolean,
    isConnected: Boolean,
    rlvaAllowsViewScript: Boolean,
    lockedReadOnlyMsg: String,
    disconnectedMsg: String,
    host: ViewerHost?,
    onStatus: (String, Boolean) -> Unit,
) {
    BuildStudioBulkScriptConfirmDialog(
        pendingBulkScriptAction = pendingBulkScriptAction,
        onPendingBulkScriptActionChange = onPendingBulkScriptActionChange,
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
            onDismiss = onDismissRecompileSheet,
        )
    }
    if (showInteractionComposer) {
        BuildStudioContentsInteractionComposerHost(
            backend = backend,
            selectedObject = selectedObject,
            boxName = boxName,
            items = items,
            editTarget = editingComposerTarget,
            canModify = canModify,
            isConnected = isConnected,
            rlvaAllowsViewScript = rlvaAllowsViewScript,
            lockedReadOnlyMsg = lockedReadOnlyMsg,
            disconnectedMsg = disconnectedMsg,
            host = host,
            onOpenInRawEditor = onOpenComposerInRawEditor,
            onDeployed = onComposerDeployed,
            onStatus = onStatus,
            onDismiss = onDismissInteractionComposer,
        )
    }
}

@Composable
private fun BuildStudioNoCopyMoveDialog(
    item: TaskInventoryItem,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDestructiveDialog(
        title = stringResource(BuildStudioR.string.world_build_studio_move_no_copy_title),
        message = stringResource(BuildStudioR.string.world_build_studio_move_to_inventory_no_copy_body, item.name),
        confirmLabel = stringResource(BuildStudioR.string.world_build_studio_move_to_inventory_no_copy_confirm),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmTestTag = "contents_move_to_inventory_no_copy_confirm",
        dismissTestTag = "contents_move_to_inventory_no_copy_dismiss",
    )
}

@Composable
private fun BuildStudioContentsInteractionComposerHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    boxName: String,
    items: List<TaskInventoryItem>?,
    editTarget: Pair<TaskInventoryItem, InteractionRuleSpec>?,
    canModify: Boolean,
    isConnected: Boolean,
    rlvaAllowsViewScript: Boolean,
    lockedReadOnlyMsg: String,
    disconnectedMsg: String,
    host: ViewerHost?,
    onOpenInRawEditor: (TaskInventoryItem) -> Unit,
    onDeployed: (TaskInventoryItem, InteractionRuleSpec) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    BuildStudioInteractionComposerSheet(
        backend = backend,
        selectedObject = selectedObject,
        primName = boxName,
        primItems = items.orEmpty(),
        initialSpec = editTarget?.second ?: InteractionBlueprint.LIGHT_SWITCH.toRuleSpec(),
        existingScriptItem = editTarget?.first,
        canModify = canModify,
        isConnected = isConnected,
        rlvaAllowsViewScript = rlvaAllowsViewScript,
        readOnlyMsg = lockedReadOnlyMsg,
        disconnectedMsg = disconnectedMsg,
        host = host,
        onOpenInRawEditor = onOpenInRawEditor,
        onDeployed = onDeployed,
        onStatus = onStatus,
        onDismiss = onDismiss,
    )
}

@Composable
private fun rememberDetectedComposerScripts(
    backend: BuildMutationBackend,
    selectedLocalId: Long,
    objId: UUID?,
    scriptItems: List<TaskInventoryItem>,
    rlvaAllowsViewScript: Boolean,
): androidx.compose.runtime.MutableState<Map<Pair<UUID, UUID?>, InteractionRuleSpec?>> {
    val state = remember(selectedLocalId, objId) {
        mutableStateOf<Map<Pair<UUID, UUID?>, InteractionRuleSpec?>>(emptyMap())
    }
    val scriptContentRevisionFlow = backend.taskScriptContentRevision
    val scriptContentRevision = if (scriptContentRevisionFlow != null) {
        scriptContentRevisionFlow.collectAsStateWithLifecycle().value
    } else {
        0L
    }
    val scriptKeySnapshot = remember(scriptItems) {
        scriptItems.map { it.itemId to it.assetId }
    }
    LaunchedEffect(
        selectedLocalId,
        objId,
        scriptKeySnapshot,
        scriptContentRevision,
        rlvaAllowsViewScript,
        backend.isLiveSession,
    ) {
        if (backend.isLiveSession && !rlvaAllowsViewScript) {
            state.value = emptyMap()
            return@LaunchedEffect
        }
        val currentKeys = scriptKeySnapshot.toSet()
        val updated = LinkedHashMap<Pair<UUID, UUID?>, InteractionRuleSpec?>()
        for (script in scriptItems) {
            val key = script.itemId to script.assetId
            if (backend.isLiveSession && key in state.value) {
                updated[key] = state.value[key]
            } else {
                val source = runCatching { backend.readTaskScriptSource(script) }.getOrNull()
                updated[key] = source?.let { InteractionLslGenerator.parseOrNull(it) }
            }
        }
        state.value = updated.filterKeys { it in currentKeys }
    }
    return state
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
