package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.BoxItemAuditResult
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TaskItemCopyResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
internal fun BuildStudioContentsCreateActionBar(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    canModify: Boolean,
    canMutateContents: Boolean,
    supportsServerInventory: Boolean,
    rlvaAllowsViewNote: Boolean,
    rlvaAllowsViewScript: Boolean,
    readOnlyMsg: String,
    isConnected: Boolean = backend.canMutate,
    lockedReadOnlyMsg: String = readOnlyMsg,
    disconnectedMsg: String = backend.disconnectedMessage,
    onShowAddItemDialog: () -> Unit,
    onOpenInteractionComposer: (() -> Unit)? = null,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val resources = context.resources
    val rlvaViewScriptRestrictedMsg = viewerStringResource(
        "core_notice_rlva_viewscript_restricted",
        "Viewing or editing scripts is blocked by RLVa restrictions.",
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        if (onOpenInteractionComposer != null) {
            ThemedButton(
                enabled = canMutateContents && (!backend.isLiveSession || rlvaAllowsViewScript),
                onClick = {
                    when {
                        !isConnected -> onStatus(disconnectedMsg, true)
                        backend.isLiveSession && !rlvaAllowsViewScript -> onStatus(rlvaViewScriptRestrictedMsg, true)
                        !canModify -> onStatus(lockedReadOnlyMsg, true)
                        else -> onOpenInteractionComposer()
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("contents_add_interaction"),
                variant = ThemedButtonVariant.PRIMARY,
            ) {
                Icon(
                    LinkpointIcons.Action.AutoFix,
                    contentDescription = null,
                    modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
                )
                Text(stringResource(BuildStudioR.string.world_build_studio_interaction_add_button))
            }
        }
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
internal fun BuildStudioScriptsStrip(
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
internal fun BuildStudioBulkUnpackActions(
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
internal fun BuildStudioContentsItemRow(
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
    isComposerScript: Boolean = false,
    onEditInComposer: ((TaskInventoryItem) -> Unit)? = null,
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (item.isScript && isComposerScript) {
                            PreflightInlineTag(
                                label = stringResource(BuildStudioR.string.world_build_studio_interaction_badge),
                                containerColor = frostedCs.primaryContainer,
                                contentColor = frostedCs.onPrimaryContainer,
                                testTag = "contents_item_composer_badge_${item.itemId}",
                            )
                        }
                    }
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
                    if (isComposerScript && onEditInComposer != null) {
                        ThemedButton(
                            enabled = if (!backend.isLiveSession) !isOfflineLocked else (rlvaAllowsViewScript && canModify),
                            onClick = { onEditInComposer(item) },
                            modifier =
                            Modifier
                                .defaultMinSize(
                                    minHeight = 48.dp,
                                ).testTag("contents_edit_in_composer"),
                            variant = ThemedButtonVariant.PRIMARY,
                        ) {
                            Icon(
                                LinkpointIcons.Action.AutoFix,
                                contentDescription = null,
                                modifier = Modifier.padding(end = LocalLinkpointDensity.current.compactSpacing),
                            )
                            Text(stringResource(BuildStudioR.string.world_build_studio_interaction_edit_in_composer))
                        }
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
