package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.BulkContentAssetType
import app.linkpoint.core.model.BulkContentPermissionScope
import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.BulkContentPermissionsResult
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Payload emitted when the resident taps Apply in [BuildStudioBulkContentPermissionsSheet].
 */
internal data class BuildStudioBulkContentPermissionsRequest(
    val scope: BulkContentPermissionScope,
    val assetTypes: Set<BulkContentAssetType>,
    val shareWithGroup: Boolean,
    val allowEveryoneCopy: Boolean,
    val nextOwnerMask: Long,
)

/**
 * Stateful host for [BuildStudioBulkContentPermissionsSheet] used by [BuildStudioSheet].
 * Manages batch execution, live progress, cancellation, and status reporting.
 */
@Composable
internal fun BuildStudioBulkContentPermissionsHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    linksetMembers: List<SimObject>,
    inspectInfo: ObjectInspectInfo?,
    propsMap: Map<UUID, ObjectInspectInfo>,
    canMutate: Boolean,
    readOnlyMessage: String,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val objectName = inspectInfo?.name?.ifBlank { null }
        ?: stringResource(R.string.world_object_fallback_name, selectedObject.localId)
    val effectiveMembers = remember(selectedObject, linksetMembers) {
        linksetMembers.ifEmpty { listOf(selectedObject) }
    }
    val modifiableLinksetPrimCount = remember(effectiveMembers, propsMap, backend.selfId, backend.activeGroupId) {
        effectiveMembers.count { prim ->
            val info = prim.fullId?.let { propsMap[it] } ?: backend.inspectInfoFor(prim.localId)
            ObjectPermissionsLogic.canModifyObject(info, backend.selfId, backend.activeGroupId)
        }
    }
    val selectedPrimModifiableCount = remember(selectedObject, inspectInfo, backend.selfId, backend.activeGroupId) {
        if (ObjectPermissionsLogic.canModifyObject(inspectInfo, backend.selfId, backend.activeGroupId)) 1 else 0
    }

    var applying by remember(selectedObject.localId) { mutableStateOf(false) }
    var progress by remember(selectedObject.localId) { mutableStateOf<BulkContentPermissionsProgress?>(null) }
    var result by remember(selectedObject.localId) { mutableStateOf<BulkContentPermissionsResult?>(null) }
    var activeJob by remember(selectedObject.localId) { mutableStateOf<Job?>(null) }

    DisposableEffect(selectedObject.localId) {
        onDispose {
            activeJob?.cancel()
            activeJob = null
        }
    }

    BuildStudioBulkContentPermissionsSheet(
        objectName = objectName,
        totalLinksetPrims = effectiveMembers.size,
        modifiableLinksetPrimCount = modifiableLinksetPrimCount,
        selectedPrimModifiableCount = selectedPrimModifiableCount,
        canMutate = canMutate,
        readOnlyMessage = readOnlyMessage,
        applying = applying,
        progress = progress,
        result = result,
        onApply = { request ->
            if (!canMutate || applying) return@BuildStudioBulkContentPermissionsSheet
            activeJob?.cancel()
            applying = true
            result = null
            progress = BulkContentPermissionsProgress(
                processedPrims = 0,
                totalPrims = if (request.scope == BulkContentPermissionScope.ENTIRE_LINKSET) effectiveMembers.size else 1,
                processedItems = 0,
                totalMatchingItems = 0,
                updatedItems = 0,
                skippedItems = 0,
                failedItems = 0,
                fetchingInventories = true,
            )
            activeJob = scope.launch {
                try {
                    val outcome = backend.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = selectedObject.localId,
                        includeLinkset = request.scope == BulkContentPermissionScope.ENTIRE_LINKSET,
                        assetTypes = request.assetTypes.mapTo(LinkedHashSet()) { it.assetTypeCode },
                        desiredNextOwnerMask = request.nextOwnerMask,
                        shareWithGroup = request.shareWithGroup,
                        allowEveryoneCopy = request.allowEveryoneCopy,
                        onProgress = { snap -> progress = snap },
                        onError = { err -> onStatus(err, true) },
                    )
                    if (outcome != null) {
                        result = outcome
                        onStatus(
                            context.getString(
                                if (outcome.cancelled) {
                                    R.string.world_build_studio_bulk_content_perms_summary_cancelled
                                } else {
                                    R.string.world_build_studio_bulk_content_perms_summary
                                },
                                outcome.updatedItems,
                                outcome.skippedItems,
                                outcome.failedItems,
                            ),
                            outcome.failedItems > 0,
                        )
                    }
                } catch (e: CancellationException) {
                    val snap = progress
                    result = BulkContentPermissionsResult(
                        traversedPrims = snap?.processedPrims ?: 0,
                        skippedPrims = 0,
                        updatedItems = snap?.updatedItems ?: 0,
                        skippedItems = snap?.skippedItems ?: 0,
                        failedItems = snap?.failedItems ?: 0,
                        cancelled = true,
                    )
                    throw e
                } finally {
                    applying = false
                    activeJob = null
                }
            }
        },
        onCancelApply = {
            activeJob?.cancel()
            activeJob = null
            applying = false
        },
        onDismiss = {
            if (!applying) {
                onDismiss()
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BuildStudioBulkContentPermissionsSheet(
    objectName: String,
    totalLinksetPrims: Int,
    modifiableLinksetPrimCount: Int,
    selectedPrimModifiableCount: Int = if (modifiableLinksetPrimCount > 0) 1 else 0,
    canMutate: Boolean,
    readOnlyMessage: String = stringResource(R.string.world_build_studio_features_read_only),
    applying: Boolean,
    progress: BulkContentPermissionsProgress?,
    result: BulkContentPermissionsResult?,
    initialScope: BulkContentPermissionScope = if (totalLinksetPrims > 1) {
        BulkContentPermissionScope.ENTIRE_LINKSET
    } else {
        BulkContentPermissionScope.SELECTED_PRIM
    },
    initialAssetTypes: Set<BulkContentAssetType> = DEFAULT_SELECTED_ASSET_TYPES,
    onApply: (BuildStudioBulkContentPermissionsRequest) -> Unit,
    onCancelApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val lookDensity = LocalLinkpointLook.current.densityTokens

    var scope by remember { mutableStateOf(initialScope) }
    var selectedAssetTypes by remember { mutableStateOf(initialAssetTypes) }
    var shareWithGroup by remember { mutableStateOf(false) }
    var allowEveryoneCopy by remember { mutableStateOf(false) }
    var nextOwnerMask by remember { mutableLongStateOf(ObjectPermissionsLogic.PERM_COPY) }

    val controlsInteractive = canMutate && !applying
    val hasValidNextOwner =
        (nextOwnerMask and (ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_TRANSFER)) != 0L
    val canApply = controlsInteractive && selectedAssetTypes.isNotEmpty() && hasValidNextOwner

    val latestApplying by rememberUpdatedState(applying)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            !(targetValue == SheetValue.Hidden && latestApplying)
        },
    )

    val displayedModifiablePrims = if (scope == BulkContentPermissionScope.ENTIRE_LINKSET) {
        modifiableLinksetPrimCount
    } else {
        selectedPrimModifiableCount
    }
    val primSubtitleCount = pluralStringResource(
        R.plurals.world_build_studio_bulk_content_perms_modifiable_prims,
        displayedModifiablePrims,
        displayedModifiablePrims,
    )
    val headerSubtitle = "$objectName · $primSubtitleCount"

    ThemedBottomSheet(
        onDismissRequest = { if (!applying) onDismiss() },
        sheetState = sheetState,
        paneTitleText = stringResource(R.string.world_build_studio_bulk_content_perms_title),
        canDismiss = !applying,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("build_bulk_content_permissions_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.controlHorizontalPadding)
                    .padding(top = lookDensity.microSpacing, bottom = density.cardPadding),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.world_build_studio_bulk_content_perms_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = cs.onSurface,
                    )
                    Text(
                        text = headerSubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("bulk_content_header_subtitle"),
                    )
                }
                ThemedIconButton(
                    onClick = { if (!applying) onDismiss() },
                    enabled = !applying,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("bulk_content_close"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.world_build_studio_close),
                    )
                }
            }

            // Scrollable Content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = density.controlHorizontalPadding, vertical = lookDensity.microSpacing),
                verticalArrangement = Arrangement.spacedBy(lookDensity.sectionSpacing),
            ) {
                if (!canMutate) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.errorContainer,
                        shape = MaterialTheme.shapes.small,
                        useDefaultBorder = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bulk_content_readonly_banner"),
                    ) {
                        Text(
                            text = readOnlyMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onErrorContainer,
                            modifier = Modifier.padding(
                                horizontal = density.screenPadding,
                                vertical = density.rowVerticalPadding,
                            ),
                        )
                    }
                }

                // Scope Selector
                Column(verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing)) {
                    Text(
                        text = stringResource(R.string.world_build_studio_bulk_content_perms_scope_label),
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    ) {
                        val selectedPrimActive = scope == BulkContentPermissionScope.SELECTED_PRIM
                        ThemedChip(
                            selected = selectedPrimActive,
                            enabled = controlsInteractive,
                            onClick = { scope = BulkContentPermissionScope.SELECTED_PRIM },
                            leadingIcon = if (selectedPrimActive) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = {
                                Text(stringResource(R.string.world_build_studio_bulk_content_perms_scope_selected))
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("bulk_content_scope_selected_prim"),
                        )
                        val linksetActive = scope == BulkContentPermissionScope.ENTIRE_LINKSET
                        ThemedChip(
                            selected = linksetActive,
                            enabled = controlsInteractive,
                            onClick = { scope = BulkContentPermissionScope.ENTIRE_LINKSET },
                            leadingIcon = if (linksetActive) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = {
                                Text(stringResource(R.string.world_build_studio_bulk_content_perms_scope_linkset))
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("bulk_content_scope_entire_linkset"),
                        )
                    }
                }

                // Section 1: Asset Types
                Column(verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.world_build_studio_bulk_content_perms_asset_types),
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface,
                        )
                        ThemedFlowActionRow(
                            horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                            verticalSpacing = lookDensity.microSpacing,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedButton(
                                onClick = { selectedAssetTypes = BulkContentAssetType.entries.toSet() },
                                enabled = controlsInteractive,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("bulk_content_asset_all"),
                            ) {
                                Text(stringResource(R.string.world_build_studio_bulk_content_perms_all))
                            }
                            ThemedButton(
                                onClick = { selectedAssetTypes = emptySet() },
                                enabled = controlsInteractive,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("bulk_content_asset_clear"),
                            ) {
                                Text(stringResource(R.string.world_build_studio_bulk_content_perms_clear))
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    ) {
                        BulkContentAssetType.entries.forEach { assetType ->
                            val isSelected = assetType in selectedAssetTypes
                            ThemedChip(
                                selected = isSelected,
                                enabled = controlsInteractive,
                                onClick = {
                                    selectedAssetTypes = if (isSelected) {
                                        selectedAssetTypes - assetType
                                    } else {
                                        selectedAssetTypes + assetType
                                    }
                                },
                                leadingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = LinkpointIcons.Status.Confirm,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                label = { Text(assetTypeLabel(assetType)) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("bulk_content_asset_${assetType.name.lowercase()}"),
                            )
                        }
                    }
                }

                // Section 2: Permissions
                Column(verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing)) {
                    Text(
                        text = stringResource(R.string.world_build_studio_bulk_content_perms_permissions),
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                    )
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = lookDensity.microSpacing),
                        ) {
                            ThemedSwitchRow(
                                title = stringResource(R.string.world_build_studio_perms_share_group),
                                checked = shareWithGroup,
                                enabled = controlsInteractive,
                                onCheckedChange = { shareWithGroup = it },
                                modifier = Modifier.testTag("bulk_content_perm_group_share"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(R.string.world_build_studio_perms_everyone_copy),
                                checked = allowEveryoneCopy,
                                enabled = controlsInteractive,
                                onCheckedChange = { allowEveryoneCopy = it },
                                modifier = Modifier.testTag("bulk_content_perm_everyone_copy"),
                            )
                            ThemedHorizontalDivider(
                                modifier = Modifier.padding(
                                    horizontal = density.controlHorizontalPadding,
                                    vertical = lookDensity.microSpacing,
                                ),
                            )
                            Text(
                                text = stringResource(R.string.world_build_studio_perms_next_owner),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(
                                    horizontal = density.controlHorizontalPadding,
                                    vertical = lookDensity.microSpacing,
                                ),
                            )
                            val updateNextOwner: (Long, Boolean) -> Unit = { bit, checked ->
                                val desired = if (checked) {
                                    nextOwnerMask or bit
                                } else {
                                    nextOwnerMask and bit.inv()
                                }
                                nextOwnerMask = ObjectPermissionsLogic.sanitizeNextOwnerMask(
                                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                                    desiredNextOwnerMask = desired,
                                    toggledBit = bit,
                                )
                            }
                            ThemedSwitchRow(
                                title = stringResource(R.string.world_build_studio_perm_modify),
                                checked = (nextOwnerMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
                                enabled = controlsInteractive,
                                onCheckedChange = { updateNextOwner(ObjectPermissionsLogic.PERM_MODIFY, it) },
                                modifier = Modifier.testTag("bulk_content_perm_next_modify"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(R.string.world_build_studio_perm_copy),
                                checked = (nextOwnerMask and ObjectPermissionsLogic.PERM_COPY) != 0L,
                                enabled = controlsInteractive,
                                onCheckedChange = { updateNextOwner(ObjectPermissionsLogic.PERM_COPY, it) },
                                modifier = Modifier.testTag("bulk_content_perm_next_copy"),
                            )
                            ThemedSwitchRow(
                                title = stringResource(R.string.world_build_studio_perm_transfer),
                                checked = (nextOwnerMask and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
                                enabled = controlsInteractive,
                                onCheckedChange = { updateNextOwner(ObjectPermissionsLogic.PERM_TRANSFER, it) },
                                modifier = Modifier.testTag("bulk_content_perm_next_transfer"),
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.world_build_studio_bulk_content_perms_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.height(density.itemSpacing))
            }

            // Pinned Bottom Footer
            ThemedHorizontalDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = density.controlHorizontalPadding,
                        vertical = density.cardPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
            ) {
                if (applying && progress != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bulk_content_progress"),
                        verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    ) {
                        if (progress.fetchingInventories || progress.totalMatchingItems <= 0) {
                            ThemedLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = stringResource(
                                    R.string.world_build_studio_bulk_content_perms_fetching,
                                    progress.processedPrims,
                                    progress.totalPrims.coerceAtLeast(1),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("bulk_content_progress_text"),
                            )
                        } else {
                            ThemedLinearProgressIndicator(
                                progress = {
                                    (progress.processedItems.toFloat() / progress.totalMatchingItems.toFloat())
                                        .coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = stringResource(
                                    R.string.world_build_studio_bulk_content_perms_progress,
                                    progress.processedItems,
                                    progress.totalMatchingItems,
                                    progress.skippedItems,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("bulk_content_progress_text"),
                            )
                        }
                    }
                } else if (result != null) {
                    val summaryText = stringResource(
                        if (result.cancelled) {
                            R.string.world_build_studio_bulk_content_perms_summary_cancelled
                        } else {
                            R.string.world_build_studio_bulk_content_perms_summary
                        },
                        result.updatedItems,
                        result.skippedItems,
                        result.failedItems,
                    )
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (result.failedItems > 0) cs.error else cs.onSurfaceVariant,
                        modifier = Modifier.testTag("bulk_content_result_summary"),
                    )
                }

                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalSpacing = lookDensity.compactSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = {
                            if (applying) {
                                onCancelApply()
                            } else {
                                onDismiss()
                            }
                        },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_content_cancel"),
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    ThemedButton(
                        onClick = {
                            onApply(
                                BuildStudioBulkContentPermissionsRequest(
                                    scope = scope,
                                    assetTypes = selectedAssetTypes,
                                    shareWithGroup = shareWithGroup,
                                    allowEveryoneCopy = allowEveryoneCopy,
                                    nextOwnerMask = nextOwnerMask,
                                ),
                            )
                        },
                        enabled = canApply,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_content_apply"),
                    ) {
                        Text(stringResource(R.string.world_build_studio_bulk_content_perms_apply))
                    }
                }
            }
        }
    }
}

private val DEFAULT_SELECTED_ASSET_TYPES: Set<BulkContentAssetType> = setOf(
    BulkContentAssetType.SCRIPT,
    BulkContentAssetType.NOTECARD,
    BulkContentAssetType.TEXTURE,
)

@Composable
private fun assetTypeLabel(assetType: BulkContentAssetType): String = when (assetType) {
    BulkContentAssetType.SCRIPT -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_script)
    BulkContentAssetType.NOTECARD -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_notecard)
    BulkContentAssetType.TEXTURE -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_texture)
    BulkContentAssetType.OBJECT -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_object)
    BulkContentAssetType.ANIMATION -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_animation)
    BulkContentAssetType.SOUND -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_sound)
    BulkContentAssetType.LANDMARK -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_landmark)
    BulkContentAssetType.CLOTHING -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_clothing)
    BulkContentAssetType.BODY_PART -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_body_part)
    BulkContentAssetType.GESTURE -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_gesture)
    BulkContentAssetType.SETTINGS -> stringResource(R.string.world_build_studio_bulk_content_perms_asset_settings)
}
