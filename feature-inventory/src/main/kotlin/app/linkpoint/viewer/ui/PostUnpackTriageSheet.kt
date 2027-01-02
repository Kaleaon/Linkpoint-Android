package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Compact post-unpack triage sheet allowing residents to file an unpacked folder into a wardrobe
 * destination folder and move selected clutter items (and optional copyable spent boxes) to Trash
 * in a single reversible batch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostUnpackTriageSheet(
    host: ViewerHost,
    folderId: UUID,
    sourceBoxItemId: UUID?,
    skippedItemCount: Int = 0,
    onDismiss: () -> Unit,
    onCompleted: (TriageBatchExecutionResult) -> Unit,
    undoExecutor: InventoryUndoExecutor? = null,
    mutationGate: InventoryMutationGateState? = null,
) {
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val effectiveMutationGate = remember(mutationGate, connectionState) {
        mutationGate ?: InventoryMutationGateState(
            isConnected = connectionState == ConnectionState.CONNECTED,
            isBusy = false,
        )
    }
    val locales = LocalConfiguration.current.locales
    val activeLocaleTags = locales.toLanguageTags()
    val activeLocale = locales.get(0) ?: Locale.getDefault()
    val plan = remember(inv, folderId, sourceBoxItemId, skippedItemCount, activeLocaleTags, activeLocale) {
        PostUnpackTriageLogic.buildTriagePlan(
            inv = inv,
            folderId = folderId,
            sourceBoxItemId = sourceBoxItemId,
            skippedItemCount = skippedItemCount,
            locale = activeLocale,
        )
    }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(plan == null) {
        if (plan == null) {
            currentOnDismiss()
        }
    }
    if (plan == null) {
        return
    }

    val context = LocalContext.current
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    val activeUndoExecutor = undoExecutor ?: remember(host.session) { ViewerSessionInventoryUndoExecutor(host.session) }

    var selectedDestinationId by remember(folderId) { mutableStateOf<UUID?>(null) }
    var manualTrashOverrides by remember(folderId) { mutableStateOf<Map<UUID, Boolean>>(emptyMap()) }
    var manualTrashSourceBox by remember(folderId, sourceBoxItemId, skippedItemCount) { mutableStateOf<Boolean?>(null) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var isApplying by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val currentPlanItemIds = remember(plan.groups) {
        plan.groups.flatMapTo(LinkedHashSet()) { group -> group.items.map { it.item.id } }
    }
    LaunchedEffect(currentPlanItemIds) {
        val pruned = manualTrashOverrides.filterKeys { it in currentPlanItemIds }
        if (pruned.size != manualTrashOverrides.size) {
            manualTrashOverrides = pruned
        }
    }
    LaunchedEffect(plan.sourceBox == null) {
        if (plan.sourceBox == null && manualTrashSourceBox != null) {
            manualTrashSourceBox = null
        }
    }
    val selectedTrashItemIds = remember(currentPlanItemIds, plan.defaultTrashItemIds, manualTrashOverrides) {
        buildSet {
            for (id in currentPlanItemIds) {
                val selected = manualTrashOverrides[id] ?: (id in plan.defaultTrashItemIds)
                if (selected) add(id)
            }
        }
    }
    val trashSourceBox = manualTrashSourceBox ?: plan.defaultTrashSourceBox

    val effectiveDestinationId = selectedDestinationId?.takeIf { it != plan.folder.parentId }
    val selectedDestinationName = effectiveDestinationId?.let { inv.folders[it]?.name }
    val allTrashIds = remember(selectedTrashItemIds, trashSourceBox, plan.sourceBox) {
        buildSet {
            addAll(selectedTrashItemIds)
            val sourceBox = plan.sourceBox
            if (trashSourceBox && sourceBox != null) {
                add(sourceBox.id)
            }
        }
    }
    val canApply = effectiveMutationGate.canMutate && !isApplying && (effectiveDestinationId != null || allTrashIds.isNotEmpty())
    val latestApplying by rememberUpdatedState(isApplying)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            !(targetValue == SheetValue.Hidden && latestApplying)
        },
    )

    ThemedBottomSheet(
        onDismissRequest = { if (!isApplying) onDismiss() },
        sheetState = sheetState,
        paneTitleText = stringResource(FeatureInventoryR.string.unpack_triage_sheet_title),
        canDismiss = !isApplying,
        compactHeightScrollAdaptive = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
        ViewportBoundedSheetBody(
            modifier = Modifier
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing)
                .testTag("post_unpack_triage_sheet"),
            horizontalPadding = 0.dp,
            header = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.unpack_triage_sheet_title),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = plan.folder.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedIconButton(
                        onClick = {
                            if (!isApplying) {
                                emitModalCloseAudio?.invoke()
                                onDismiss()
                            }
                        },
                        enabled = !isApplying,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("post_unpack_triage_close"),
                        // ui-audio-quiet: closing modal sheet emits sheet close transition audio
                        playInteractionSound = false,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(UiComponentsR.string.action_close),
                            tint = contentCs.onSurfaceVariant,
                        )
                    }
                }

                ThemedHorizontalDivider()
            },
            body = { listModifier ->
                Column(
                    modifier = listModifier
                        .verticalScroll(rememberScrollState())
                        .padding(
                            horizontal = LocalLinkpointDensity.current.sectionSpacing,
                            vertical = LocalLinkpointDensity.current.cardPadding,
                        )
                        .testTag("post_unpack_triage_body"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                ) {
                    if (!effectiveMutationGate.isConnected || (!isApplying && effectiveMutationGate.isBusy)) {
                        InventoryMutationGateNotice(gateState = effectiveMutationGate)
                    }
                    if (!errorMessage.isNullOrBlank()) {
                        ThemedInlineStatusBanner(
                            message = errorMessage.orEmpty(),
                            tone = StatusBadgeTone.ERROR,
                            icon = null,
                            modifier = Modifier.testTag("post_unpack_triage_error"),
                        )
                    }

                    // Section 1: Destination Wardrobe Folder
                    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.unpack_triage_destination_section),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            for (suggested in plan.suggestedWardrobeFolders) {
                                val isSelected = effectiveDestinationId == suggested.id
                                ThemedChip(
                                    onClick = {
                                        selectedDestinationId = if (isSelected) null else suggested.id
                                    },
                                    selected = isSelected,
                                    enabled = !isApplying && suggested.id != plan.folder.parentId,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = LinkpointIcons.Inventory.Folder,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = suggested.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier.testTag("post_unpack_triage_suggest_${suggested.typeDefault}"),
                                )
                            }
                            ThemedButton(
                                onClick = { showFolderPicker = true },
                                enabled = !isApplying,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("post_unpack_triage_choose_folder"),
                            ) {
                                Text(stringResource(FeatureInventoryR.string.unpack_triage_choose_folder))
                            }
                        }
                        Text(
                            text = if (selectedDestinationName != null) {
                                stringResource(FeatureInventoryR.string.unpack_triage_selected_destination, selectedDestinationName)
                            } else {
                                stringResource(FeatureInventoryR.string.unpack_triage_keep_current_folder)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("post_unpack_triage_destination_label"),
                        )
                    }

                    // Section 2: Optional Spent Box
                    plan.sourceBox?.let { spentBox ->
                        Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.unpack_triage_spent_box_section),
                                style = MaterialTheme.typography.labelMedium,
                                color = contentCs.onSurfaceVariant,
                            )
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = LocalLinkpointDensity.current.cardPadding),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                                    ) {
                                        ThemedCheckboxRow(
                                            title = spentBox.name,
                                            summary = stringResource(FeatureInventoryR.string.unpack_triage_trash_spent_box_hint),
                                            checked = trashSourceBox,
                                            onCheckedChange = { manualTrashSourceBox = it },
                                            enabled = !isApplying,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("post_unpack_triage_spent_box_checkbox"),
                                        )
                                        if (plan.sourceBoxIsNoCopy) {
                                            NoCopyBadge(modifier = Modifier.testTag("post_unpack_triage_spent_box_no_copy"))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Section 3: Grouped Unpacked Items
                    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.unpack_triage_items_section),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                        )
                        if (plan.groups.isEmpty()) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.unpack_triage_no_items),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                            )
                        } else {
                            for (group in plan.groups) {
                                Text(
                                    text = stringResource(
                                        FeatureInventoryR.string.unpack_triage_group_header,
                                        stringResource(group.category.labelRes()),
                                        group.items.size,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                                ThemedSurface(
                                    role = ThemedSurfaceRole.TILE,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("post_unpack_triage_group_${group.category.name.lowercase()}"),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = LocalLinkpointDensity.current.cardPadding),
                                    ) {
                                        group.items.forEachIndexed { index, entry ->
                                            if (index > 0) {
                                                ThemedHorizontalDivider()
                                            }
                                            val isChecked = entry.item.id in selectedTrashItemIds
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                                            ) {
                                                ThemedCheckboxRow(
                                                    title = entry.item.name,
                                                    checked = isChecked,
                                                    onCheckedChange = { checked ->
                                                        manualTrashOverrides = manualTrashOverrides + (entry.item.id to checked)
                                                    },
                                                    enabled = !isApplying,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("post_unpack_triage_item_${entry.item.id}"),
                                                )
                                                if (entry.isNoCopy) {
                                                    NoCopyBadge(
                                                        modifier = Modifier.testTag("post_unpack_triage_no_copy_${entry.item.id}"),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Footer Actions
                    val confirmLabel = when {
                        effectiveDestinationId != null && allTrashIds.isNotEmpty() -> pluralStringResource(
                            FeatureInventoryR.plurals.unpack_triage_confirm_file_and_trash,
                            allTrashIds.size,
                            allTrashIds.size,
                        )

                        effectiveDestinationId != null -> stringResource(FeatureInventoryR.string.unpack_triage_confirm_file_only)

                        allTrashIds.isNotEmpty() -> pluralStringResource(
                            FeatureInventoryR.plurals.unpack_triage_confirm_trash_only,
                            allTrashIds.size,
                            allTrashIds.size,
                        )

                        else -> stringResource(FeatureInventoryR.string.unpack_triage_confirm_default)
                    }

                    AdaptiveCompactActionRow(
                        spacing = densityTokens.listSpacing,
                        primaryAction = { buttonModifier ->
                            ThemedButton(
                                onClick = { if (!isApplying) onDismiss() },
                                enabled = !isApplying,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = buttonModifier.testTag("post_unpack_triage_cancel"),
                            ) {
                                Text(stringResource(UiComponentsR.string.action_cancel))
                            }
                        },
                        secondaryAction = { buttonModifier ->
                            ThemedButton(
                                onClick = {
                                    if (!canApply || !effectiveMutationGate.canMutate) return@ThemedButton
                                    performHaptic(HapticEffect.CONFIRM)
                                    scope.launch {
                                        isApplying = true
                                        errorMessage = null
                                        try {
                                            val result = PostUnpackTriageLogic.executePostUnpackTriageBatch(
                                                inv = host.session.inventory.value,
                                                folderId = folderId,
                                                destinationFolderId = effectiveDestinationId,
                                                trashItemIds = allTrashIds,
                                                executor = activeUndoExecutor,
                                                undoCoordinator = host.inventoryUndoCoordinator,
                                                context = context,
                                            )
                                            when {
                                                result.scopeChanged -> onDismiss()

                                                result.hasChanges || result.failedCount == 0 -> onCompleted(result)

                                                result.folderMoveFailed && result.failureDetails.isEmpty() ->
                                                    errorMessage = context.getString(FeatureInventoryR.string.core_notice_inv_move_folder_failed)

                                                else -> errorMessage = result.failureDetails.joinToString("\n").ifBlank {
                                                    context.getString(FeatureInventoryR.string.world_action_error_request_failed)
                                                }
                                            }
                                        } catch (err: CancellationException) {
                                            throw err
                                        } catch (err: Exception) {
                                            errorMessage = err.toUserFacingError(
                                                context,
                                                fallbackMessage = context.getString(
                                                    FeatureInventoryR.string.world_action_error_request_failed,
                                                ),
                                            )
                                        } finally {
                                            isApplying = false
                                        }
                                    }
                                },
                                enabled = canApply,
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = buttonModifier.testTag("post_unpack_triage_confirm"),
                            ) {
                                Text(confirmLabel, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        },
                    )
                }
            },
        )
    }

    if (showFolderPicker) {
        val candidateFolders = remember(inv, folderId, activeLocaleTags, activeLocale) {
            PostUnpackTriageLogic.eligibleWardrobeMoveTargets(
                inv = inv,
                movingFolderIds = listOf(folderId),
                locale = activeLocale,
            )
        }
        InventoryDestinationFolderPickerDialog(
            title = stringResource(FeatureInventoryR.string.unpack_triage_picker_title),
            inv = inv,
            worldInput = host.worldInput,
            candidateFolders = candidateFolders,
            currentParentId = plan.folder.parentId,
            disableCurrentParent = true,
            filterTestTag = "post_unpack_triage_folder_filter",
            dialogTestTag = "post_unpack_triage_folder_picker",
            onSelectFolder = { dest ->
                selectedDestinationId = dest.id
                showFolderPicker = false
            },
            onDismiss = { showFolderPicker = false },
        )
    }
}

@Composable
private fun NoCopyBadge(
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val warningColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.chipShape,
        containerColor = warningColors.container,
        modifier = modifier,
    ) {
        Text(
            text = stringResource(FeatureInventoryR.string.unpack_triage_no_copy_badge),
            style = MaterialTheme.typography.labelSmall,
            color = warningColors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = look.densityTokens.textButtonHorizontalPadding, vertical = 2.dp),
        )
    }
}

private fun UnpackTriageCategory.labelRes(): Int = when (this) {
    UnpackTriageCategory.WEARABLE -> FeatureInventoryR.string.unpack_triage_category_wearables
    UnpackTriageCategory.ATTACHMENT -> FeatureInventoryR.string.unpack_triage_category_attachments
    UnpackTriageCategory.HUD -> FeatureInventoryR.string.unpack_triage_category_huds
    UnpackTriageCategory.DEMO_OR_ALT_SIZE -> FeatureInventoryR.string.unpack_triage_category_demo_or_alt_sizes
    UnpackTriageCategory.LANDMARK -> FeatureInventoryR.string.unpack_triage_category_landmarks
    UnpackTriageCategory.NOTECARD -> FeatureInventoryR.string.unpack_triage_category_notecards
    UnpackTriageCategory.SCRIPT -> FeatureInventoryR.string.unpack_triage_category_scripts
    UnpackTriageCategory.OTHER -> FeatureInventoryR.string.unpack_triage_category_other
}
